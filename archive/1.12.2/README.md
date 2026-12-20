# Minecraft 1.12.2 · Four Winds Roadworks 0.7.2

0.7.2 is the final release for Forge 14.23.5.2859 and Legacy Fabric generation 1 on Minecraft 1.12.2. The two ports retain the earlier four-road generator. Neither has the Road Editor.

[Download the source archive](four-winds-roadworks-1.12.2-0.7.2-sources.zip). It includes both ports, their shared Java sources, textures, translations, lighthouse templates, checks, Gradle wrappers and the original build notes. Dependencies and JDKs are external.

Extract the ZIP into a separate directory to keep the historical settings and resources together. From that directory, use the matching wrapper.

- **Forge** uses JDK 8. Change to `ports/forge-1.12.2` and run `./gradlew build`.
- **Legacy Fabric** uses the root wrapper on JDK 21 with a JDK 8 toolchain. Run `./gradlew -p ports/legacy-fabric-1.12.2 build`.

Use `gradlew.bat` on Windows. Each project writes its JAR to its own `build/libs` folder. The active repository retains the four-road generator for existing Minecraft 1.16.5 worlds.
