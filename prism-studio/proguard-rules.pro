# SPDX-License-Identifier: Apache-2.0
# Prism archetypes are instantiated by name and their @Composable interface method is
# invoked through PrismArchetype. R8's whole-program optimizer can otherwise drop the
# overridden Render method from ProgrammableArchetype, leaving only the interface bridge
# and causing AbstractMethodError at runtime.
-keep class org.prismengine.** { *; }
-keep interface org.prismengine.** { *; }
-keepclassmembers class org.prismengine.** { *; }
