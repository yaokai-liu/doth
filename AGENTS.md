## Tech Stack
- Game: Minecraft 26.4 (Java 27)
- Loader: Fabric (Loom 1.20-SNAPSHOT, Gradle 9.9.4)
- Mod ID: doth

## Run Method
- Do NOT use the command line to build or run. Always use the run configuration: `Build`, `Minecraft Client`, `Minecraft Server`, etc.

## Rules
- Never assume 1.20/1.21 APIs; verify classes against project dependencies before editing.
- Keep client-only rendering and keybindings separated from common/server code.
- After every feature change, run configuration `build` and fix all warnings/errors tied to new code.
- Include matching JSON models, blockstates, recipes, and `en_us`/`zh_cn` lang entries for every new item or block.
- If a new package is required dependency, SAY OUT Both if is a development dependency or a mod dependency.
