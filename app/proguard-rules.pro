# Keep ONNX Runtime JNI classes & native method bridges
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# Keep custom views inflated from activity_main.xml
-keep class com.airdix.crowdcounter.ui.** {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# Keep CameraX reflection-based providers/configs
-keep class androidx.camera.** { *; }
-dontwarn androidx.camera.**

# Keep enum values used by target/slice selectors
-keepclassmembers enum com.airdix.crowdcounter.ml.** { *; }
