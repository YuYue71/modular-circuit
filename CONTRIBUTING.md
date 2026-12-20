# Contributing

Use JDK 17 and the checked-in Gradle wrapper. Run `./gradlew runClient` with a separate development world. Follow the [worked example](docs/adding-a-feature.md) and [translation guide](docs/localization.md). Keep feature state in the feature and release world references in onDisable.

Build with `./gradlew clean build`. In your pull request describe the expected output, game version, how to reproduce it and what happens when the master switch is off. Check resizing, language changes and reconnects. Include only source, necessary resources and public documentation.
