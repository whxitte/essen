# ESSEN Android release shrinking (R8)
-keepattributes *Annotation*, InnerClasses, Signature
-keepclassmembers @kotlinx.serialization.Serializable class ** { *** Companion; static ** INSTANCE; kotlinx.serialization.KSerializer serializer(...); }
-keep class **$$serializer { *; }
-dontobfuscate
