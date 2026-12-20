# Releasing

The library publishes an Android AAR, sources JAR, Javadoc JAR, Gradle metadata, and POM. Local publication is verified with `./gradlew :korusync-android:publishToMavenLocal`.

Before a Maven Central release, the owner must verify the `io.github.geo-free` namespace, register a Central Portal token, and configure a GPG signing key. Store these as GitHub environment secrets named `MAVEN_CENTRAL_USERNAME`, `MAVEN_CENTRAL_PASSWORD`, `SIGNING_IN_MEMORY_KEY`, and `SIGNING_IN_MEMORY_KEY_PASSWORD`. Protect the `maven-central` environment with a required reviewer.

Update `CHANGELOG.md`, then run the **Prepare Maven Central release** workflow manually with the desired version. It builds and tests the library, then uploads a signed deployment. Inspect and publish that deployment in Central Portal. The workflow does not perform the final Portal publication. Tag the matching commit after validation.

For a local release, supply the same secrets as Gradle properties and run `./gradlew :korusync-android:publishToMavenCentral -PkorusyncReleaseSigning=true -PVERSION_NAME=<version>`. Do not put credentials or private keys in this repository.
