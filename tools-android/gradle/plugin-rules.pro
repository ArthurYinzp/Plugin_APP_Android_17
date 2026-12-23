# R8 rules for plugin packages. Shared libraries and the SDK are compile-only (provided by the host),
# so R8 keeps every reference to them as written; only the plugin's own code is optimised.
# The host creates the entry class reflectively by name and calls it only through ToolPlugin.
-keep class * implements com.zpyin.tools.sdk.ToolPlugin {
    public <init>();
    public *;
}

# Plugin classes keep their real names under com.zpyin.tools.plugin.<id>. Obfuscated names (a, b, ...)
# would collide with the host's own obfuscated classes, and parent-first loading would pick the host's.
# exportPlugin fails if any class ends up outside the plugin's package.
-dontobfuscate
