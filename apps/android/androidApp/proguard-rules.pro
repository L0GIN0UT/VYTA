# Project-specific R8 rules. Library consumer rules are applied automatically.
-dontwarn org.slf4j.**
-dontwarn java.lang.management.**

# Type-safe navigation looks the route serializers up at runtime by class; keep the routes and their serializers.
-keep @kotlinx.serialization.Serializable class app.vyta.ui.nav.** { *; }
-keepclassmembers @kotlinx.serialization.Serializable class app.vyta.ui.nav.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
