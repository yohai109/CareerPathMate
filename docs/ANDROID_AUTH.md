# Android account and Auth screens (#68)

This document covers the client side of the Auth contract in
[`supabase/docs/auth.md`](../supabase/docs/auth.md). Hosted staging/production
configuration, Google clients, SMTP delivery and provider-side linking remain
operator work; this document describes what the app does once those values are
supplied.

## Build configuration

Only public client values belong in the Android build:

| Gradle input | Environment variable | Purpose |
| --- | --- | --- |
| `supabaseUrl` | `SUPABASE_URL` | Supabase project URL, for example `https://<ref>.supabase.co`. |
| `supabaseAnonKey` | `SUPABASE_ANON_KEY` | Public anon/publishable key. RLS still protects data. |
| `supabaseAuthRedirectScheme` | `SUPABASE_AUTH_REDIRECT_SCHEME` | Custom URL scheme registered by the manifest. Defaults to `careerpathmate`. |

Example local staging build:

```bash
SUPABASE_URL=https://<staging-ref>.supabase.co \
SUPABASE_ANON_KEY=<staging-anon-key> \
SUPABASE_AUTH_REDIRECT_SCHEME=careerpathmate-staging \
./gradlew assembleDebug
```

Never place the service-role key, database password, Google web client secret
or SMTP password in Gradle properties, `BuildConfig`, resources or a build log.

When the URL or key is absent the app is deliberately **unconfigured**: guest
tracking still works and the account screen says that sign-in is not available
in that build. It does not invent a staging project or fall back to a fake
provider.

The manifest registers exactly one callback host:

```
<scheme>://auth-callback
```

The scheme must match the exact allowlist value for that environment. Production
uses `careerpathmate`; staging uses `careerpathmate-staging`. Keep the two lists
disjoint, as described in the Supabase Auth documentation.

## Screens and return paths

| Screen | Purpose | Successful return |
| --- | --- | --- |
| Account | Guest explanation, local-only storage, Sign in, Create account, return to tracker. Signed in: display name, email, connected methods, eligible credential changes and sign-out. | Tracker or an Auth screen. |
| Sign in | Google, email/password, forgot password, create account. | Tracker after a verified session. |
| Sign up | Google or email/password with password confirmation. | Email waiting screen, or tracker if confirmation is disabled. |
| Forgot password | Sends recovery mail; never reveals whether an address exists. | Email waiting screen. |
| Email waiting | Shows the address, resend with a 60-second cooldown, use a different email, back to sign in. | Tracker remains available. |
| Auth callback | Exchanges a confirmation, recovery, invite or OAuth code exactly once. | Tracker, or the recovery completion screen. |
| Recovery completion | Sets a new password from the short-lived recovery session. | Tracker after the account workspace opens. |

Back navigation can dismiss every account screen; nothing blocks guest use.
Completed flows pop the Auth stack back to the jobs list.

## Callback handling

Cold and warm starts are both handled in `MainActivity`:

- A manifest custom-scheme intent opens `authCallbackFragment` with the original
  URI as a navigation argument.
- `singleTop` + `onNewIntent` route a warm callback through the same destination.
- The launch URI is consumed so activity recreation cannot replay it.
- The callback result and handled URI are kept in saved state. A process
  recreation restores the result instead of exchanging a single-use code again.
- PKCE verifiers are stored in app-private encrypted preferences and cleared
  after use. Expired, replayed, malformed or untrusted codes show a retry state.

Supported callbacks include `?code=` (PKCE), implicit `#access_token=` +
`#refresh_token=`, and Supabase error parameters such as `error_code=otp_expired`.
No token, code or full email address is logged.

## Account workspace isolation

`WorkspaceManager` is still the single source of the active workspace. The Auth
repository opens `Workspace.account(userId)` only after:

1. a refresh, sign-in, signup or callback returns a session, **and**
2. the user's email is confirmed.

A pending recovery session and every failure/cancellation keep the guest
workspace active. A stored refresh token is validated before an account
workspace is reopened after process death. An offline restore never exposes the
previous account's rows; it keeps guest mode and retains the encrypted token for
a later retry.

Guest and account jobs remain isolated by the existing Room workspace IDs.

## Signed-in account settings

The Account screen is a live view of the verified session:

- Display name is the user's own `profiles.display_name`. A change is written only
  to that row; the app never accepts a user/owner id from the form.
- Email and the connected provider names come from the verified Auth user. The
  Google-only option is distinct from email/password: a Google-only user can add
  a first password, but cannot open password-only email/password change forms
  until that password identity exists.
- Email changes require the current password for a fresh session, then store a
  PKCE email-change flow. Supabase keeps the old address active until both
  confirmation links are opened; the callback activates the same user id.
- Password changes require the current password for an email identity. A
  Google-only user can add a password without inventing one.
- Profile refresh, offline, rate-limit, weak-password, reauthentication and
  server failures render inline with a retry option where retry is meaningful.

Signing out cancels that account's sync chain immediately, clears the encrypted
session and pending Auth flow, returns to guest mode, and pops account-specific
navigation. The account's local rows, cursor and durable outbox are deliberately
left untouched and remain addressable only by the same account workspace. The
confirmation states this before sign-out. `AuthSyncSessionProvider` still rejects
a token whose user does not match the active workspace, so another account can
neither read nor submit the retained queue. A same-user sign-in reopens the same
workspace and resumes it.

A restored activity remembers which workspace its back stack belonged to. If
that workspace is no longer active after session restoration (sign-out, expiry,
or an account switch), the stack is dropped back to the tracker instead of
exposing the previous user's settings or job screens.

## Sync integration

`AuthModule` binds `SyncSessionProvider` to `AuthSyncSessionProvider`. That provider exposes
the current verified Supabase access token only when the active `WorkspaceManager` account
matches the stored session user. The encrypted store is also used while `restoreSession()`
is refreshing, so a sync scheduled immediately after `openAccount` cannot race the state
publication.

After a verified sign-in, signup, callback, recovery completion or successful session
restore, the repository opens the account workspace. The sync process layer observes that
switch and enqueues network-constrained work. Guest, unconfirmed, failed and signed-out
states keep the guest workspace and never get a cloud token. If the access token expires,
sync keeps the durable outbox queued and records that reauthentication is required rather
than dropping local work.

The opted-in `SUPABASE_URL` and `SUPABASE_ANON_KEY` values are shared by Auth and sync. They
remain empty by default; no hosted project or credential is invented by this change.

## Accessibility and themes

- Email and password fields expose Android autofill hints and password toggles.
- Inline field errors use Material text-input error state and polite live
  regions; network/status messages are announced.
- Screens scroll and keep 48 dp touch targets for large text and RTL layouts.
- All colors come from the existing light/dark Material 3 theme.
- Guest, loading, success, offline, rate-limit, credential, cancellation,
  expired-link and account-linking states have distinct text.

## Tests

```bash
./gradlew testDebugUnitTest
./gradlew lintDebug
```

Unit tests cover form validation, callback parsing, one-time callback handling,
loading/error/cancellation state transitions, resend cooldown, and the rule that
only a verified session opens an account workspace. Account settings tests cover
provider-specific actions, verification-required email changes, fresh-session
password rules, immediate sign-out with queued edits, same-user resume, account
switch state clearing, profile retry, and stale-navigation reset. Robolectric
layout and activity tests cover the account destination and representative UI
states.

Hosted integration is still external: signup, verification, Google, recovery,
email change, account linking, expiry/replay and release-signed deep links must
be exercised against the staging project once #69 supplies real credentials and
allowlist values.
