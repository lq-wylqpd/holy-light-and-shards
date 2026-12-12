To build from source with full Electroblob's Wizardry Redux & YSM 3.0 Molang integration,
place these two compile-only mod jars into this `libs/` directory (or pass `-PlibsDir=/path/to/mods`):

1. `electroblobs-wizardry-redux-0.8.10-forge.jar` (or newer 1.20.1 Forge release)
2. `ysm-3.0-snap2-forge+mc1.20.1.jar` (provides both YSM 3.0 API and Molang annotation processor)

Then run:
  ./gradlew clean build
