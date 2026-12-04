# Project-specific R8 rules.
#
# Most of this project's runtime dependencies ship their own consumer ProGuard
# rules, so they do not need to be repeated here:
#   * Hilt keeps its reflective entry points (hilt-android proguard.txt).
#   * Room keeps RoomDatabase constructors (room-runtime proguard.txt); DAOs,
#     entities and type converters are referenced statically from generated code.
#   * Navigation Safe Args keeps the reflective NavArgs.fromBundle method
#     (navigation-common proguard.txt); argument classes are resolved through a
#     reified KClass by navArgs().
#   * ViewBinding classes are referenced statically from app code.
# The Android default rules also keep enum values()/valueOf(), which Room and
# Safe Args use when persisting enum names.
#
# The rules below cover the references R8 cannot see from bytecode alone.

# Custom views are inflated from layout XML by fully qualified class name, so
# their names and XML constructors must survive shrinking and obfuscation.
-keep public class com.yohai.careerpathmate.customviews.** {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# Fragment and dialog destinations are instantiated by name from the navigation
# graph XML, and the Navigation component requires a public no-arg constructor.
# DialogFragment destinations inherit from Fragment, so this covers them too.
-keep class com.yohai.careerpathmate.screens.** extends androidx.fragment.app.Fragment {
    public <init>();
}

# Keep line information so Play Console can deobfuscate release stack traces with
# the mapping file produced by R8.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
