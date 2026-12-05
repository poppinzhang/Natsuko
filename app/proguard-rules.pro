# The bundled OCR engine uses name-based JNI and a native progress callback.
-keep class com.googlecode.tesseract.android.TessBaseAPI { *; }
-keepclasseswithmembernames,includedescriptorclasses class com.googlecode.** { native <methods>; }
