package com.poppinzhang.natsuko.processing;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import kotlin.ranges.IntRange;

/** FP32 inference for the bundled Baidu LAC Lite two-layer bidirectional GRU and linear-chain CRF. */
public final class LacPersonModel {
    /** Maximum original UTF-16 length of one OCR line. Skip oversized lines without truncating names. */
    public static final int MAX_LINE_LENGTH = 512;
    private static final int VOCABULARY = 8224;
    private static final int HIDDEN = 48;
    private static final int GATES = 3 * HIDDEN;
    private static final int TAGS = 49;

    private final float[] embeddings;
    private final Direction[] directions;
    private final float[] projection;
    private final float[] projectionBias;
    private final float[] transitions;
    private final Map<Integer, Integer> wordIds;
    private final int unknownId;
    private final int personBegin;
    private final int personInside;

    /** Takes ownership of all four streams, including when a bundled asset is incomplete. */
    public static LacPersonModel load(InputStream weights, InputStream words, InputStream normalization,
                                      InputStream tags) throws IOException {
        try (weights; words; normalization; tags) {
            return new LacPersonModel(new DataInputStream(new BufferedInputStream(weights)), words, normalization, tags);
        }
    }

    private LacPersonModel(DataInputStream weights, InputStream words, InputStream normalization,
                           InputStream tags) throws IOException {
        if (weights.readInt() != 0x4c414331) throw new IOException("Invalid LAC1 header");
        embeddings = tensor(weights, VOCABULARY, HIDDEN);
        directions = new Direction[4]; // forward, backward for each layer
        for (int i = 0; i < directions.length; i++) {
            directions[i] = new Direction(weights, i < 2 ? HIDDEN : 2 * HIDDEN);
        }
        projection = tensor(weights, 2 * HIDDEN, TAGS);
        projectionBias = tensor(weights, 1, TAGS);
        transitions = tensor(weights, TAGS + 2, TAGS);
        if (weights.read() != -1) throw new IOException("Unexpected trailing LAC weights");

        Map<String, String> vocabulary = dictionary(words);
        Map<Integer, Integer> canonical = new HashMap<>();
        int oov = -1;
        for (int id = 0; id < VOCABULARY; id++) {
            String word = vocabulary.get(Integer.toString(id));
            if ("OOV".equals(word)) oov = id;
            else canonical.put(singleCodePoint(word), id);
        }
        if (oov < 0 || vocabulary.size() != VOCABULARY || canonical.size() != VOCABULARY - 1) {
            throw new IOException("Invalid LAC vocabulary");
        }
        unknownId = oov;
        wordIds = new HashMap<>(canonical);
        // q2b.dic converts one code point exactly once before the word.dic lookup.
        for (Map.Entry<String, String> entry : dictionary(normalization).entrySet()) {
            wordIds.put(singleCodePoint(entry.getKey()), canonical.getOrDefault(singleCodePoint(entry.getValue()), oov));
        }

        Map<String, String> tagNames = dictionary(tags);
        int begin = -1, inside = -1;
        for (int id = 0; id < TAGS; id++) {
            String name = tagNames.get(Integer.toString(id));
            if (name == null) throw new IOException("Incomplete LAC tag dictionary");
            if (name.equals("PER-B")) begin = id;
            if (name.equals("PER-I")) inside = id;
        }
        if (begin < 0 || inside < 0) throw new IOException("Missing LAC person tags");
        personBegin = begin;
        personInside = inside;
    }

    private static float[] tensor(DataInputStream input, int rows, int columns) throws IOException {
        if (input.readInt() != rows || input.readInt() != columns || input.readUnsignedByte() != 0) {
            throw new IOException("Unexpected LAC FP32 tensor shape or encoding");
        }
        float[] data = new float[rows * columns];
        for (int i = 0; i < data.length; i++) {
            data[i] = input.readFloat();
            if (!Float.isFinite(data[i])) throw new IOException("Invalid LAC FP32 weight");
        }
        return data;
    }

    private static Map<String, String> dictionary(InputStream stream) throws IOException {
        int limit = 128 * 1024; // The largest of the three bundled UTF-8 tables is under 73 kB.
        byte[] bytes = stream.readNBytes(limit + 1);
        if (bytes.length == 0 || bytes.length > limit) throw new IOException("Invalid LAC dictionary size");
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8));
        Map<String, String> entries = new HashMap<>();
        String line;
        while ((line = reader.readLine()) != null) {
            int tab = line.indexOf('\t');
            if (tab < 1 || tab == line.length() - 1 || line.indexOf('\t', tab + 1) >= 0) {
                throw new IOException("Invalid LAC dictionary entry");
            }
            // The later official PER/LOC/ORG/TIME aliases override earlier POS names for the same ID.
            entries.put(line.substring(0, tab), line.substring(tab + 1));
        }
        return entries;
    }

    private static int singleCodePoint(String word) throws IOException {
        if (word == null || word.codePointCount(0, word.length()) != 1) throw new IOException("Invalid LAC character");
        return word.codePointAt(0);
    }

    /** Inclusive UTF-16 ranges in the original line. All inference scratch space belongs to this call. */
    public List<IntRange> personRanges(String text) {
        if (text.isEmpty() || text.length() > MAX_LINE_LENGTH) return Collections.emptyList();
        List<IntRange> ranges = new ArrayList<>();
        int[] offsets = new int[text.length()];
        int count = 0;
        for (int offset = 0; offset < text.length();) {
            int cp = text.codePointAt(offset);
            int next = offset + Character.charCount(cp);
            boolean singleSpace = cp == ' ' && (offset == 0 || text.charAt(offset - 1) != ' ')
                    && (next == text.length() || text.charAt(next) != ' ');
            if (singleSpace) {
                // Tesseract inserts a single ASCII space between some Han glyphs. Other single spaces
                // (e.g. before a number) are useful context for the trained model.
                if (offset == 0 || next == text.length() || !isHan(text.codePointBefore(offset))
                        || !isHan(text.codePointAt(next))) offsets[count++] = offset;
            } else if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
                appendPeople(text, offsets, count, ranges);
                count = 0;
            } else {
                offsets[count++] = offset;
            }
            offset = next;
        }
        appendPeople(text, offsets, count, ranges);
        return ranges;
    }

    private void appendPeople(String text, int[] offsets, int count, List<IntRange> ranges) {
        int firstHan = 0;
        while (firstHan < count && !isHan(text.codePointAt(offsets[firstHan]))) firstHan++;
        if (firstHan == count) return;

        float[][] sequence = new float[count][HIDDEN];
        for (int i = 0; i < count; i++) {
            int id = wordIds.getOrDefault(text.codePointAt(offsets[i]), unknownId);
            System.arraycopy(embeddings, id * HIDDEN, sequence[i], 0, HIDDEN);
        }
        for (int layer = 0; layer < 2; layer++) {
            float[][] joined = new float[count][2 * HIDDEN];
            directions[layer * 2].run(sequence, joined, false);
            directions[layer * 2 + 1].run(sequence, joined, true);
            sequence = joined;
        }
        int[] path = decode(sequence);
        for (int start = 0; start < count; start++) {
            if (path[start] != personBegin) continue;
            int last = start;
            while (last + 1 < count && path[last + 1] == personInside) last++;
            // LAC can include an adjacent emoji or space in a PER token (e.g. "📦陈雨宁").
            int firstName = start, lastName = last;
            while (firstName <= lastName && isDecoration(text.codePointAt(offsets[firstName]))) firstName++;
            while (lastName >= firstName && isDecoration(text.codePointAt(offsets[lastName]))) lastName--;
            if (firstName <= lastName && isHanName(text, offsets, firstName, lastName)) {
                int end = offsets[lastName] + Character.charCount(text.codePointAt(offsets[lastName]));
                ranges.add(new IntRange(offsets[firstName], end - 1));
            }
            start = last;
        }
    }

    private static boolean isHan(int cp) {
        return Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN;
    }

    private static boolean isDecoration(int cp) {
        return cp == ' ' || Character.getType(cp) == Character.OTHER_SYMBOL && !isHan(cp);
    }

    private static boolean isHanName(String text, int[] offsets, int start, int last) {
        for (int i = start; i <= last; i++) {
            int cp = text.codePointAt(offsets[i]);
            if (isHan(cp)) continue;
            // Chinese transliterations may contain a middle dot between Han components.
            if (cp != '·' || i == start || i == last || !isHan(text.codePointAt(offsets[i - 1]))
                    || !isHan(text.codePointAt(offsets[i + 1]))) return false;
        }
        return true;
    }

    private static final class Direction {
        private final float[] inputWeights;
        private final float[] recurrentWeights;
        private final float[] bias;

        Direction(DataInputStream weights, int inputSize) throws IOException {
            inputWeights = tensor(weights, inputSize, GATES);
            bias = tensor(weights, 1, GATES);
            recurrentWeights = tensor(weights, HIDDEN, GATES);
            float[] recurrentBias = tensor(weights, 1, GATES);
            for (int i = 0; i < GATES; i++) bias[i] += recurrentBias[i];
        }

        void run(float[][] sequence, float[][] joined, boolean reverse) {
            float[] hidden = new float[HIDDEN], reset = new float[HIDDEN], gates = new float[GATES];
            for (int step = 0; step < sequence.length; step++) {
                int t = reverse ? sequence.length - 1 - step : step;
                System.arraycopy(bias, 0, gates, 0, GATES);
                addProduct(sequence[t], inputWeights, 0, gates, 0, GATES);
                // Paddle stores [update, reset] together, then the reset-hidden candidate matrix.
                addProduct(hidden, recurrentWeights, 0, gates, 0, 2 * HIDDEN);
                for (int i = 0; i < HIDDEN; i++) {
                    gates[i] = sigmoid(gates[i]);
                    reset[i] = sigmoid(gates[HIDDEN + i]) * hidden[i];
                }
                addProduct(reset, recurrentWeights, 2 * HIDDEN * HIDDEN, gates, 2 * HIDDEN, HIDDEN);
                for (int i = 0; i < HIDDEN; i++) {
                    float candidate = (float) Math.tanh(gates[2 * HIDDEN + i]);
                    hidden[i] = (1 - gates[i]) * hidden[i] + gates[i] * candidate;
                }
                System.arraycopy(hidden, 0, joined[t], reverse ? HIDDEN : 0, HIDDEN);
            }
        }
    }

    private static float sigmoid(float value) {
        return (float) (1 / (1 + Math.exp(-value)));
    }

    /** Adds row vector × row-major matrix to the selected output columns. */
    private static void addProduct(float[] input, float[] weights, int weightOffset,
                                   float[] output, int outputOffset, int columns) {
        for (float value : input) {
            for (int j = 0; j < columns; j++) output[outputOffset + j] += value * weights[weightOffset++];
        }
    }

    private int[] decode(float[][] sequence) {
        // CRF rows 0 and 1 are start and end scores. The remaining rows are indexed by the previous tag.
        byte[] back = new byte[sequence.length * TAGS];
        float[] previous = new float[TAGS], scores = new float[TAGS], emission = new float[TAGS];
        for (int t = 0; t < sequence.length; t++) {
            System.arraycopy(projectionBias, 0, emission, 0, TAGS);
            addProduct(sequence[t], projection, 0, emission, 0, TAGS);
            if (t == 0) {
                System.arraycopy(transitions, 0, scores, 0, TAGS);
            } else {
                Arrays.fill(scores, Float.NEGATIVE_INFINITY);
                for (int from = 0; from < TAGS; from++) {
                    int row = (from + 2) * TAGS;
                    for (int to = 0; to < TAGS; to++) {
                        float score = previous[from] + transitions[row + to];
                        if (score > scores[to]) {
                            scores[to] = score;
                            back[t * TAGS + to] = (byte) from;
                        }
                    }
                }
            }
            for (int tag = 0; tag < TAGS; tag++) previous[tag] = scores[tag] + emission[tag];
        }
        int best = 0;
        for (int tag = 1; tag < TAGS; tag++) {
            if (previous[tag] + transitions[TAGS + tag] > previous[best] + transitions[TAGS + best]) best = tag;
        }
        int[] path = new int[sequence.length];
        for (int t = path.length - 1; t >= 0; t--) {
            path[t] = best;
            best = back[t * TAGS + best];
        }
        return path;
    }
}
