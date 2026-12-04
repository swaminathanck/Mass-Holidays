# Jackson reads and writes the app state and Claude's replies by reflection.
-keep class app.drillbook.core.** { *; }
-keep class kotlin.Metadata { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations
-keep class com.fasterxml.jackson.** { *; }
-keep class com.anthropic.** { *; }
-keep class kotlin.reflect.** { *; }
-dontwarn **
