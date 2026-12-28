# Evaluation-only R8 rules. This file is registered for the Release build type on every
# build, but R8 consumes it only when minification runs. Passing
# -PshixinShrinkEvaluation=true enables minify/shrinkResources for evaluation only;
# default Release/Debug behavior is unchanged.

# JNI entry points in libshixin.so (symbols are derived from these names and descriptors).
-keep class app.shixin.mail.MainActivity { native <methods>; }
-keep class app.shixin.mail.AttachmentPolicy { native <methods>; }

# JavaMail / Activation are reflective and loaded through provider/resource discovery.
# Keep all members conservatively; do not strip service metadata or META-INF resources.
-keep class javax.mail.** { *; }
-keep class javax.activation.** { *; }
-keep class com.sun.mail.** { *; }

# Preserve metadata commonly required by reflection, generics, and inner-class handling.
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes InnerClasses,EnclosingMethod
