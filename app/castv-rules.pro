# [OPT-BUILD-1] Reglas de R8 para CASTV.
# Postura segura: el código propio (com.castv.app) se conserva entero porque tiene JNI (Whisper)
# y no se puede probar aquí; R8 quita solo lo que sobra de las librerías (Media3, Material,
# AppCompat...) y shrinkResources quita los recursos que nadie usa.
-keep class com.castv.app.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }

# Para que los errores del /log y de Android muestren archivo y línea
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# Avisos de librerías que no se usan aquí (no son errores)
-dontwarn org.nanohttpd.**
-dontwarn javax.annotation.**
-dontwarn org.checkerframework.**
-dontwarn org.jspecify.**
# [CAMARAS-6] libvlc llama a sus clases desde código nativo: R8 no debe quitarlas ni renombrarlas.
-keep class org.videolan.** { *; }
-dontwarn org.videolan.**
# [CAMARAS-ALERTA-2b] TensorFlow Lite llama a sus clases desde código nativo; sus clases opcionales de GPU no se usan.
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**
# [SEPARA-1b] ONNX Runtime llama a sus clases desde código nativo.
-keep class ai.onnxruntime.** { *; }
# [MAGNET-53] libtorrent4j llama a sus clases desde código nativo.
-keep class org.libtorrent4j.** { *; }
-dontwarn org.libtorrent4j.**
