# Steward

Steward is an independent fork of the Bitwarden Android app, not affiliated with
Bitwarden. It adds autofill/TOTP improvements, a Secure PIN with optional
duress PIN, per-item autofill exclusions, generator and theme polish, and a
community Vaultwarden server preset.

Keep Steward as light as possible: no new dependencies, large assets, or Play
Services unless there is a clear, reviewed reason. Prefer small, targeted
changes to fork code over refactoring upstream Bitwarden code. Work lands on
`beta` first; `main` only moves after audit and on-device smoke testing.

## Build and test

Builds run on a Raspberry Pi-class ARM host (Orange Pi) with the Android SDK;
Gradle there is slow, so run targeted tests, not the full suite, unless a
change is broad. Release APKs use the F-Droid flavor; CI uses the standard
flavor, so a green F-Droid-flavor run does not prove the standard flavor.

CI shards (`.github/workflows/test.yml`), run the ones a change touches:

- Static analysis: `./gradlew detekt lintStandardDebug lintDebug :detekt-rules:test`
- App data: `./gradlew :app:testStandardDebugUnitTest --tests "com.x8bit.bitwarden.data.*"`
- App UI platform: `./gradlew :app:testStandardDebugUnitTest --tests "com.x8bit.bitwarden.ui.platform.*"`

Note: detekt is configured with `autoCorrect = true`, so running it can
rewrite files in place. Check `git status` after a detekt run and do not
commit unrelated formatting churn.

## Code Review Rules

### Review breadth

- Review broadly, not only for merge-blocking P0/P1 defects. Also report
  P2 issues that could plausibly matter: correctness bugs, security
  hardening gaps, data-loss or account-lockout risks, autofill and
  Credential Manager edge cases, accessibility and D-pad/keypad usability
  problems, and maintainability issues likely to cause future bugs.
- For each finding, give the file and line, explain the concrete failure
  scenario (inputs/state, what goes wrong, who is affected), and suggest
  the smallest fix or test that would settle it. Prefer a few well-evidenced
  findings over speculation; label uncertain findings as questions.
- Do not spend review comments on pure style nits already covered by
  detekt/lint (line length, magic numbers, formatting, naming taste) unless
  the style issue hides a real bug or security problem.

### Security

- Flag any weakening of authentication or unlock: master password, PIN,
  biometric, system-PIN, or second-factor checks must never be bypassed,
  made optional, or compared non-constantly where a verifier is involved.
- Secure PIN, system PIN, and biometrics are mutually exclusive unlock
  methods. Enabling one must disable the others; flag any path where two
  remain active, or where changing a PIN silently deletes or bypasses the
  duress PIN.
- The duress PIN must only ever wipe the account being unlocked, never other
  accounts, and remaining accounts must be left locked. Flag any change that
  could land the user in another already-unlocked account after a wipe.
- Never log, persist, or transmit vault contents, passwords, PINs, TOTP
  seeds, tokens, or key material. Flag new logging near credential, passkey,
  autofill, or sync code, and any secret committed to the repo.
- Autofill exclusions are local-only and per-account. Excluded items must not
  appear in autofill datasets, inline suggestions, the picker, fill-time
  TOTP, or Credential Manager get/create flows, while remaining visible in
  normal in-app search and view.
- Credential and passkey flows must keep their existing origin/package
  checks; flag any relaxation of URI/package matching or user-verification
  requirements.

### Correctness

- Multi-account behavior is a recurring failure mode: check account
  switching, soft logout, and lock state whenever unlock, exclusion, or
  settings code changes. Exclusions and settings must not vanish or leak
  across accounts after logout/login.
- Watch for sync races: in-flight sync must not write encrypted data back
  after a duress wipe or logout, and local deletions must not be resurrected
  by a stale sync.
- Check excluded-item handling in every surface, not just the main autofill
  path: picker/manual search, Credential Manager password and passkey
  get/create, custom/identity/card field fill, and save prompts.
- Prefer tests that reproduce the bug over mock-only assertions; when mocks
  are used, flag unstubbed calls that would throw at runtime.

### Android

- Minimum SDK is 29. Any API 30+ call (for example dynamic color schemes,
  which need API 31) needs a direct `Build.VERSION.SDK_INT` guard that lint
  can see, with a working fallback below it.
- The primary test device is a CAT S22 Flip: small screen, physical keypad
  and D-pad, no fingerprint sensor. Unlock must work fully from the keypad
  (digits type, center/Enter submits, Back deletes), and UI must remain
  usable at small sizes and with D-pad focus navigation.
- Do not assume Play Services, a fingerprint sensor, or a large display is
  available.

### Style

- Detekt has a baseline (`detekt-baseline.xml`) for pre-existing fork
  issues. New code must not add new detekt or lint findings; do not fix
  baseline entries with mass reformatting in unrelated changes.
- Keep changes minimal and in the fork's existing style. Flag broad
  refactors, renamed upstream symbols, or formatting-only churn mixed into
  functional changes.
