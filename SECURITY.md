# Security Policy

## Supported versions

Flux is a single-maintainer project. Security fixes land on `main` and in the
next release; only the latest release is supported.

| Version | Supported |
| :--- | :--- |
| Latest release | ✅ |
| Older releases | ❌ |

## Reporting a vulnerability

Please **do not** open a public issue for security problems — especially not
with secrets, tokens, or exploit details.

Use GitHub's private vulnerability reporting instead:
**Security → Report a vulnerability** on this repository
(<https://github.com/dwip-the-dev/Flux/security/advisories/new>).

Include:
- What the issue is and where (component/file)
- Impact and how to reproduce it
- Any suggested fix, if you have one

As a small project, acknowledgement is best-effort (usually within a week).
Fixes are prioritized by severity; credit will be given in the advisory unless
you prefer to stay anonymous.

## Notes on secrets & privacy

- Flux stores user-supplied API keys/tokens (TMDB, Trakt, Simkl, debrid,
  AniList, Stremio) in the app's private on-device preferences. They are never
  committed to this repository, and any report containing them will be treated
  as a compromised credential — rotate the key.
- Never paste passwords or tokens into issues, PRs, or chat logs tied to this
  project. If you think a credential leaked, revoke it at the provider first,
  then report here.
- Scraper/indexer sources only fetch publicly served pages/APIs; they do not
  bypass paywalls, logins, or bot checks, and degrade to no results when a
  site blocks automated access.
