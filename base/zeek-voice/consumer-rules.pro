# Optional sherpa-onnx JNI classes when a compatible native runtime is packaged alongside
# Ensemble's existing ONNX Runtime (AutoMix Beat This).
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**
