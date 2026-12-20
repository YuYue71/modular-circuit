# Modular Circuit | 模組電路

[繁體中文](README.zh-TW.md) · [Add a feature](docs/adding-a-feature.md) · [API](docs/feature-api.md)

Explore possible redstone update orders and manage client tools from one searchable list. Version 0.1.0 includes the priority permutation calculator. The source API is designed for contributors building analog, digital and encoding tools.

## Install

Use Minecraft Java 1.20.4, Java 17, Fabric Loader 0.15.11, Fabric API 0.97.3+1.20.4 and [MaLiLib 0.18.3](https://modrinth.com/mod/malilib/version/YYfmFXPZ). Build with `./gradlew build` or `.\gradlew.bat build` on Windows. Copy `build/libs/modular-circuit-0.1.0+mc1.20.4.jar` and both dependencies into the client mods directory. Use a separate instance when trying new mods. No server installation is needed.

## First run

In a world, hold Y and tap C or enter `/modularcircuit`. Open the calculator under Timing, enter `A,B,C` and generate six rows. Select a row to inspect its order. The model generates permutations. It cannot observe a remote server's tick queue. The display limit is 100,000 rows. Copy All accepts up to 2,000.

| Input | Effect |
| --- | --- |
| Y + C | Manage tools and bindings |
| Y + X | Suspend or resume features while preserving preferences |
| P | Open the calculator |

Rebind P if you use the old standalone calculator or another tool with that key. Select a binding and release the desired keyboard combination. Backspace clears it and Esc cancels. The category button cycles categories. The enabled filter shows toggles, so clear it to see actions. Settings live in `config/modular_circuit/config.json`. The client follows the game language with English fallback.

The calculator originates from [Redstone Priority Calculator](https://github.com/YuYue71/redstone-priority-calculator). [MIT](LICENSE).
