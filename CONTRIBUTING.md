# Contributing to Steward

Steward is an independent fork of `bitwarden/android`, maintained by
@AsherRose1. It is not affiliated with Bitwarden Inc. Contributions here
should be about Steward; upstream Bitwarden bugs and feature requests belong
in the upstream project, and account/support questions belong with your
server operator (see `SECURITY.md` for security reports).

## Which branch

- Open pull requests against the **`beta`** branch. That is where Steward
  development lands first.
- `main` is the more conservative snapshot branch and may lag `beta`; do not
  target it unless the maintainer asks you to.

## Building

You need JDK 21 and the Android SDK, as for upstream.

```sh
# F-Droid flavor (no Google Play Services / Firebase), debug build:
./gradlew :app:assembleFdroidDebug

# Standard flavor debug build:
./gradlew :app:assembleStandardDebug
```

Release signing keys are not in this repository. Never commit a keystore,
signing password, token, or any other secret; sign your own builds with your
own key.

## Tests

Run the tests relevant to your change, for example:

```sh
./gradlew :app:testFdroidDebugUnitTest
./gradlew :app:testStandardDebugUnitTest
```

For a narrower run, pass `--tests "<fully.qualified.TestClass>"`. If a test
fails on a clean `beta` checkout too, say so in the pull request instead of
working around it silently.

## Static analysis (detekt)

```sh
./gradlew detekt
```

Detekt uses `detekt-config.yml` with an existing baseline in
`detekt-baseline.xml`. The baseline records pre-existing findings so new code
is held to the rules without first fixing the whole tree:

- Do not regenerate or expand the baseline just to make new findings in your
  change disappear. Fix the finding, or explain in the pull request why it
  should be baselined.
- If your change legitimately removes baselined code, removing the now-stale
  baseline entries is welcome.
- `./gradlew detekt` should pass before you ask for review; mention any
  pre-existing failure you could not fix.

## Pull requests

- Keep changes focused, and describe what changed and how you tested it
  (see the pull request template).
- UI changes should include screenshots where practical.
- Autofill, unlock, and other security-sensitive changes should call out the
  threat model explicitly: what could fill/unlock, under what user action,
  and what fails closed. Steward autofill is always user-initiated; do not
  add silent fill.
- Do not rebrand Steward back to Bitwarden, and keep upstream attribution and
  license notices intact.

## Issues

Use the issue templates in this repository for Steward bugs. Blank issues are
allowed if none of the templates fit. Security issues must not be filed
publicly — follow `SECURITY.md` instead.
