package com.poppinzhang.natsuko;

import android.app.Activity;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import java.util.ArrayList;

/**
 * Stand-in external foreground app (separate UID and task from Natsuko) that constructs and
 * dispatches fresh share intents to `CropBlackBorderShare` while staying on screen.
 *
 * Constructing fresh `Intent` instances inside the test-APK UID satisfies Android 16's Intent
 * Redirect Hardening when granting temporary read access to `CropShareTestProvider`.
 */
public final class CropShareTestHostActivity extends Activity {
    public static final String EXTRA_SHARE_SPECS = "share_specs";
    public static final String EXTRA_FINISH = "finish";

    public static final String SPEC_ACTION = "action";
    public static final String SPEC_TARGET_PACKAGE = "target_package";
    public static final String SPEC_TARGET_CLASS = "target_class";
    public static final String SPEC_MIME_TYPE = "mime_type";
    public static final String SPEC_STREAM_URIS = "stream_uris";
    public static final String SPEC_CLIP_URIS = "clip_uris";
    public static final String SPEC_GRANT_READ = "grant_read";
    public static final String SPEC_HISTORY_REPLAY = "history_replay";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        View view = new View(this);
        view.setBackgroundColor(Color.rgb(46, 125, 50));
        setContentView(view);
        handleCommand(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleCommand(intent);
    }

    private void handleCommand(Intent intent) {
        if (intent == null) return;
        if (intent.getBooleanExtra(EXTRA_FINISH, false)) {
            finishAndRemoveTask();
            return;
        }
        ArrayList<Bundle> specs = intent.getParcelableArrayListExtra(EXTRA_SHARE_SPECS, Bundle.class);
        if (specs == null || specs.isEmpty()) return;
        getWindow().getDecorView().post(() -> {
            for (Bundle spec : specs) {
                startActivity(buildShareIntent(spec));
            }
        });
    }

    private Intent buildShareIntent(Bundle spec) {
        String action = spec.getString(SPEC_ACTION, Intent.ACTION_SEND);
        String targetPackage = spec.getString(SPEC_TARGET_PACKAGE);
        String targetClass = spec.getString(SPEC_TARGET_CLASS);
        String mimeType = spec.getString(SPEC_MIME_TYPE, "image/png");
        ArrayList<String> streamStrings = spec.getStringArrayList(SPEC_STREAM_URIS);
        ArrayList<String> clipStrings = spec.getStringArrayList(SPEC_CLIP_URIS);
        boolean grantRead = spec.getBoolean(SPEC_GRANT_READ, true);
        boolean historyReplay = spec.getBoolean(SPEC_HISTORY_REPLAY, false);

        Intent share = new Intent(action)
                .setComponent(new ComponentName(targetPackage, targetClass))
                .setType(mimeType);
        if (grantRead) {
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        if (historyReplay) {
            share.addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY);
        }
        if (streamStrings != null && !streamStrings.isEmpty()) {
            if (Intent.ACTION_SEND.equals(action)) {
                share.putExtra(Intent.EXTRA_STREAM, Uri.parse(streamStrings.get(0)));
            } else {
                ArrayList<Uri> uris = new ArrayList<>(streamStrings.size());
                for (String value : streamStrings) {
                    uris.add(Uri.parse(value));
                }
                share.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
            }
        }
        if (clipStrings != null && !clipStrings.isEmpty()) {
            ClipData clip = ClipData.newRawUri("Share", Uri.parse(clipStrings.get(0)));
            for (int index = 1; index < clipStrings.size(); index++) {
                clip.addItem(new ClipData.Item(Uri.parse(clipStrings.get(index))));
            }
            share.setClipData(clip);
        }
        return share;
    }
}
