# Room, ML Kit y WorkManager aportan sus propias reglas. Se conservan las líneas para que el registro de errores sea legible.
-keepattributes SourceFile,LineNumberTable

# Sora Editor (LGPL 2.1): se conserva entero y con sus nombres, para que se pueda sustituir por otra versión.
-keep class io.github.rosemoe.sora.** { *; }
-dontwarn io.github.rosemoe.sora.**
