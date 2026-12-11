# Test Utils JVM changelog
## [3.5.0] - UNRELEASED
### Breaking Changes
* None.

### New Features
* Added support for integration tests that run against a zep-dev Environment, in `com.zepben.testutils.integration`:
  * `@IntegrationTest` tags a test class `integration`, runs it on one thread, and hides a passing test's output while
    leaving `beforeAll` setup visible. Use it directly, or on an application's own annotation that adds its
    `ApplicationExtension`.
  * `ApplicationExtension` connects to an application and prepares it once per JUnit run, and prints the Environment's
    pod logs to stderr if preparation fails.
  * `EnvironmentDescription` reads `zep-dev environment describe` output from `INTEGRATION_ENVIRONMENT`, and gives a
    Kubernetes client pinned to the Environment's context and the addresses it publishes.
  * `assertReleaseReady` checks that a Helm release is deployed and its pods are Ready.
  * `eventually`, `integrationHttpClient`, `awaitSuccessfulGet`, `podLogs`, `Diagnostics` and `Database` for polling,
    HTTP, pod logs, failure diagnostics and Postgres access.
  * `ewb.EwbInstaller` and `ewb.EwbDataSet` install network, customer and diagram databases into an Environment's EWB.
  * Their dependencies (Kubernetes client, Ktor client, kotlinx serialization and coroutines, PostgreSQL, EWB SDK) are
    `provided`: add the ones you use to your project.

### Enhancements
* `TestClassValidator` accepts integration test classes (those carrying `@IntegrationTest`, directly or through
  another annotation) without a `SystemLogExtension`, and reports any that also have one.

### Fixes
* None.

### Notes
* None.

## [3.4.0] - 2026-11-10
### Breaking Changes
* None.

### New Features
* Added OpenTelemetry metric testing functionality. 
  * Added `withCapturedMetrics` function for capturing metrics in tests.
  * Added `MetricsCapture` interface for test environments that capture metrics.

### Enhancements
* None.

### Fixes
* None.

### Notes
* None.

## [3.3.1] - 2026-04-22
### Fixes
* Fixed errors in the `TestClassValidator` with detection and validation of inner/nested test classes and their log
  extensions.

## [3.3.0] - 2026-04-21
### Breaking Changes
* None.

### New Features
* Added `TestClassValidator`, which should be used by all repos to validate their tests are configured correctly by
  creating a test and calling `TestClassValidator.validate`.

### Enhancements
* None.

### Fixes
* None.

### Notes
* None.

## [3.2.0] - 2026-04-08
### Breaking Changes
* This project requires JVM 17 to compile

### New Features
* None.

### Enhancements
* None.

### Fixes
* None.

### Notes
* Updated Kotlin from `1.9.24` to `2.3.20`

## [3.1.0] - 2026-03-18
### Breaking Changes
* None.

### New Features
* None.

### Enhancements
* None.

### Fixes
* None.

### Notes

* Updated Kotlin from `1.9.10` -> `1.9.24`.

## [3.0.0] - 2025-12-16
### Breaking Changes
* In Kotlin, SystemLogExtension needs to be instantiated inside the companion objects of a test class.

### New Features
* None.

### Enhancements
* SystemLogExtension now correctly mutes all output, even output of objects constructed within a test class but outside
  a test, if told to do so.

### Fixes
* None.

### Notes
* None.


## [2.1.0] - 2025-08-08

### Breaking Changes

* None.

### New Features

* None.

### Enhancements

* None.

### Fixes

* Stopped `DefaultAnswer` from throwing `NullPointerException` for types that have not been supplied that can
  return `null`.

### Notes

* None.

## [2.0.0] - 2024-02-21

### Breaking Changes

* Update super pom to 0.34.x.
* Moved the Vert.x test utils into the vertx-utils library to remove a cyclic dependency.
* Updated remaining classes to Kotlin. Classes are the same, but accessors will have changed if you are in Kotlin.
* Removed redundant dependencies which will impact projects using these as transitive dependencies. Please import any
  missing dependencies directly.

### New Features

* None.

### Enhancements

* Added Kotlin helpers for `DefaultAnswer.of` and `DefaultAnswer.and` taking a type parameter rather than a class
  argument. e.g. `DefaultAnswer.of<Int>(100)` vs `DefaultAnswer.of(Int::class.java, 100)`

### Fixes

* None.

### Notes

* None.

---

## [1.2.0]

### Breaking Changes

* None.

### New Features

* None.

### Enhancements

* None.

### Fixes

* None.

### Notes

* None.

---

## [1.1.0]

### Breaking Changes

* None.

### New Features

* None.

### Enhancements

* None.

### Fixes

* None.

### Notes

* None.

---

## [1.0.0]

Initial release.
