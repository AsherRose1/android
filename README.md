# Steward

Steward is an independent fork of the Bitwarden Android password manager
(`bitwarden/android`), focused on better Android autofill and on working well
with self-hosted and community servers. It is **not affiliated with, endorsed
by, or supported by Bitwarden Inc.** Bitwarden is a trademark of Bitwarden
Inc.; upstream code remains © Bitwarden Inc. and contributors, licensed under
GPL-3.0 (see `LICENSE.txt`).

## What Steward changes

- **TOTP autofill** — one-time codes are offered in autofill, including on
  fields that use `tel`/numeric input types.
- **Custom-field autofill** — vault custom fields are matched to form fields
  (with safeguards for sensitive fields), instead of only username/password.
- **Class-scoped multi-field fill** — related fields (name, contact, address,
  card) fill together from Identity/card items, with same-origin and
  duplicate checks. Filling is always user-initiated from the picker; there
  is no silent fill.
- **Exclude from autofill** — individual vault items can be excluded from
  autofill suggestions.
- **System PIN unlock** — optional unlock with the phone's own device
  credential (PIN/pattern/password) via Android Keystore
  `AUTH_DEVICE_CREDENTIAL`, mutually exclusive with biometric unlock and
  failing closed to the master password. Anyone who knows the phone PIN can
  unlock the vault in this mode.
- **Secure PIN (duress)** — an optional separate PIN which, when entered at
  unlock, logs the active account out and deletes its local encrypted vault
  data instead of unlocking. The server-side vault is untouched; signing back
  in requires the master password.
- **Themes** — custom themes including an OLED true-black option and
  dynamic-color support.
- **Generator polish** — passphrase generation by total length and custom
  special-character sets.
- **Server choices** — host selection offers bitwarden.com, bitwarden.eu,
  **vaultwarden.com (https://vault.vaultwarden.com), a community premium
  features server**, and self-hosted. The vaultwarden.com option is a
  community server, not an official Bitwarden server.
- **Steward branding** — its own name, S-keyhole icon, and splash, with
  upstream attribution kept in About and license notices.

## Branches, versions, and downloads

- `beta` is the active development branch and where new Steward work lands
  first. `main` is the more conservative snapshot branch and may lag `beta`.
- Planned version naming is of the form `2026.11.0-steward.2` (upstream base
  version plus a Steward suffix). Builds already in the tree may still carry
  the plain upstream-style version name until that naming is applied.
- Downloadable builds are published on the
  [GitHub Releases](https://github.com/AsherRose1/steward/releases) page.
  The latest release may lag the `beta` branch, so check the release date and
  notes before assuming a beta fix is in a downloadable build.
- Install a release APK only if you are comfortable sideloading and verifying
  what you install. Keep your master password known and keep backups of your
  vault before switching password managers.

## Status

Early, actively developed fork. The autofill and unlock changes have been
through repeated code review, but Steward has not had a formal third-party
security audit and is not yet presented as a finished daily-driver
replacement. Smoke testing of new builds is ongoing. Use it with that in
mind, keep your master password known, and keep backups of your vault.

## Building

Standard Android/Gradle project inherited from upstream (JDK 21). The
`fdroid` flavor builds without Google Play Services / Firebase; the
`standard` flavor includes them. For example:

```sh
./gradlew :app:assembleFdroidDebug
```

Release signing keys are **not** in this repository; build and sign release
builds with your own key. See `CONTRIBUTING.md` for the beta-branch workflow,
tests, and detekt.

## Security

See `SECURITY.md`. Steward-specific issues are reported privately through
this repository; upstream Bitwarden issues go to Bitwarden through its own
channels.

## License

GPL-3.0, same as upstream. See `LICENSE.txt`. Steward is an independent fork
and is not affiliated with, endorsed by, or supported by Bitwarden Inc.
