# Native code looks these up by name; R8 must not rename or remove them.
-keep class app.hashcheck.NativeBridge { *; }
-keep interface app.hashcheck.ProgressListener { *; }
-keepclassmembers class * implements app.hashcheck.ProgressListener {
    public boolean onProgress(long);
}
