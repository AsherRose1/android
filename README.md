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
- **System PIN unlock** — optional unlock with the phone's own device
  credential (PIN/pattern/password) via Android Keystore
  `AUTH_DEVICE_CREDENTIAL`, mutually exclusive with biometric unlock and
  failing closed to the master password. Anyone who knows the phone PIN can
  unlock the vault in this mode.
- **Steward branding** — its own name, S-keyhole icon, and splash, with
  upstream attribution kept in About and license notices.
- **Server choices** — host selection offers bitwarden.com, bitwarden.eu,
  **vaultwarden.com (https://vault.vaultwarden.com), a community premium
  features server**, and self-hosted. The vaultwarden.com option is a
  community server, not an official Bitwarden server.

## Status

Early, actively developed fork. It is used daily by its maintainer and has
been through repeated independent code audits of the autofill and unlock
changes, but it has not had a formal third-party security audit. Use it with
that in mind, keep your master password known, and keep backups of your
vault.

## Building

Standard Android/Gradle project inherited from upstream. The `fdroid` flavor
builds without Google Play Services. Signing keys are not in this
repository; build and sign with your own key.

## License

GPL-3.0, same as upstream. See `LICENSE.txt`.
