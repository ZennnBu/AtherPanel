# Build validation

The GitHub Actions pipeline validates the project with JDK 25, runs the Gradle test task, builds the plugin JAR, verifies that the JAR contains `plugin.yml` and the AetherPanel main class, and uploads the packaged artifact.

Expected artifact: `AetherPanel-1.0.0.jar`.
