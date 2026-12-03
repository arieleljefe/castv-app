# [SMB-1] jcifs-ng carga clases por su nombre y BouncyCastle registra sus algoritmos por texto: R8 no debe quitarlos.
-keep class jcifs.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }
-keep class org.bouncycastle.jcajce.provider.** { *; }
-dontwarn jcifs.**
-dontwarn org.bouncycastle.**
-dontwarn org.slf4j.**
-dontwarn javax.servlet.**
-dontwarn javax.naming.**
-dontwarn org.ietf.jgss.**
