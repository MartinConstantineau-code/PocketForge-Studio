# Testing

## Layers

| Layer | What | Where |
| --- | --- | --- |
| JVM unit/Robolectric | 64 tests: persistence contract, draft store, staged regeneration, verified deletion cleanup, incremental editor, spec/compat matrix, backup crypto, generators, crypto round-trips, SQL dialects | `app/src/test` |
| Node contract tests | 24 tests of `forge_persistence.js`: verified saves, retry, quota exhaustion, unavailable database, bridge exceptions, repeated submission, restart persistence | `tools/js_tests/persistence.test.js` |
| Generated-output validation | every template's generated HTML is syntax-validated as JS and checked for the v2 runtime contract | `tools/js_tests/validate_generated.js` |
| On-device instrumented | encrypted preview persistence/isolation, verified deletion lifecycle end-to-end | `app/src/androidTest` |
| CI | all of the above on every PR plus Flutter compile of the actually generated export and html runner | `.github/workflows/android-ci.yml` |

## Running locally

```bash
export JAVA_HOME=<jdk21> ANDROID_HOME=<sdk>
./gradlew :app:testDebugUnitTest          # JVM suite
node tools/js_tests/persistence.test.js   # runtime contract
./gradlew :app:connectedDebugAndroidTest  # needs emulator/device
```

## Rules

- Never weaken tests or suppress legitimate failures to obtain green CI.
- New data-integrity behavior ships with regression tests first.
