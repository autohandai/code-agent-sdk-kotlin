# Publishing

`build.gradle.kts` configures `maven-publish` (`mavenKotlin` publication) with JAR, `-sources.jar`, `-javadoc.jar`, complete POM metadata, and optional in-memory PGP signing (`GPG_SIGNING_KEY` and `GPG_SIGNING_PASSWORD`).

## Local Verification

```bash
./gradlew check assemble publishToMavenLocal
```
