# Security Policy

Steward is an independent fork of the Bitwarden Android app. It is not
affiliated with, endorsed by, or supported by Bitwarden Inc., and Steward
does not operate Bitwarden's security program.

## Reporting a Steward-specific issue

If you believe you have found a security issue in Steward-specific code or
behavior (for example its autofill changes, Secure PIN / duress handling,
exclude-from-autofill, themes, or server presets), please report it privately
first:

1. Preferred: use GitHub private vulnerability reporting for this repository
   if it is available — go to the repository's **Security** tab and choose
   **Report a vulnerability**.
2. If that option is not available, contact the maintainer through GitHub
   (@AsherRose1) and ask for a private channel before sending details.

Please do not open a public issue with exploit details, and do not include
real vault contents, master passwords, tokens, or other people's data in a
report. A minimal reproduction with a test account is enough.

Give the maintainer a reasonable amount of time to investigate and fix the
issue before public disclosure.

## Upstream Bitwarden issues

Issues that affect upstream Bitwarden itself (not just this fork) should be
reported to Bitwarden through Bitwarden's own channels, not here. Steward
cannot accept reports on Bitwarden's behalf, and reports sent here about
upstream-only issues may simply be redirected upstream.

Likewise, account, billing, and support questions for bitwarden.com /
bitwarden.eu or any other server belong with that server's operator, not
with this repository.

## Scope notes

- Only interact with accounts and servers you own or have explicit permission
  to test.
- Denial of service, spamming, and social engineering are out of scope.
- Steward is an early fork and has not had a formal third-party security
  audit. Keep your master password known and keep backups of your vault.
