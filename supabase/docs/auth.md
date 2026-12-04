# Supabase Auth configuration and account linking

This is the repository-side Auth contract for issue #69. It covers the local
Supabase CLI configuration, environment-specific reference fragments, email
templates, Android OAuth redirect allowlists, trusted account linking, SMTP and
rate limits.

The hosted staging/production projects, Google Cloud clients, SMTP provider and
their secrets are not configured by this repository change. An authorized
operator must apply the settings below. Until the staging checklist at the end
passes with a release-signed Android build, the issue #69 acceptance criteria
remain open even though the repository configuration is complete.

## Files

| Path | Purpose |
| --- | --- |
| `supabase/config.jsonc` | Local Auth settings: confirmations, password-change reauthentication, templates and baseline rate limits. |
| `supabase/auth/config.staging.example.jsonc` | Auth-only staging reference. Not a complete CLI config. |
| `supabase/auth/config.production.example.jsonc` | Auth-only production reference. Not a complete CLI config. |
| `supabase/auth/templates/` | Committed HTML bodies used by local GoTrue and copied to hosted email templates. |
| `.env.staging.example` / `.env.production.example` | Variable names and placeholders. Real values stay in ignored files or a secret manager. |
| `scripts/test-supabase-auth-config.sh` | Static checks for the local config, reference fragments, templates, env templates and secret boundaries. |
| `docs/provisioning.md` | Project creation, migration deployment and environment separation. |

## Value classification

| Value | Classification | Where it belongs |
| --- | --- | --- |
| Supabase project ref, project URL, anon/publishable key | Public client configuration | Ignored env file, then Android build configuration. RLS still protects data. |
| Google **web** OAuth client ID | Public identifier | Supabase Auth provider settings. Not a secret, but environment-specific. |
| Google **web** OAuth client secret | **Secret** | Supabase dashboard or secret manager only. Never in git, Android, logs or PR text. |
| Google Android OAuth client | Public configuration | Google Cloud project, identified by package name and signing-certificate SHA-1. No client secret. |
| Android debug/release certificate SHA-1 | Non-secret fingerprint | Google Cloud Android client and operator records. Do not guess or fabricate it. |
| SMTP host, port, username, sender address | Environment configuration | Supabase dashboard. Username may also be sensitive; treat it as non-public. |
| SMTP password/API key | **Secret** | Supabase dashboard or secret manager only. Never in git or Android. |
| DB password, DB URL, Supabase access token, service-role key | **Secret** | Secret manager and ignored operator env file only. Service role is never in Android. |
| Site URL, exact redirect URLs, sender name, rate limits | Environment configuration | Versioned reference fragments and the hosted dashboard. |

The templates and example files deliberately contain placeholders or `env(...)`
references. A value containing `replace-with-`, `.invalid` or `env(` is not a
real credential or allowlist entry.

## Local development

`supabase/config.jsonc` is the local CLI configuration:

- Public email/password signup is enabled.
- Email confirmation is required before the first sign-in.
- Email changes require confirmation from both the old and new address.
- Password and email changes require a recent session or reauthentication.
- Manual identity linking is enabled for authenticated users.
- Confirmation, recovery, invitation, magic-link, email-change and
  reauthentication templates point at `supabase/auth/templates/`.
- Anonymous sign-ins, SMS and Web3 are disabled.
- Email sends are limited to 30 per hour; sign-up/sign-in and token
  verification requests are limited to 30 per five minutes per IP.

Start the local stack from the repository root:

```bash
supabase start
supabase status
```

Local confirmation and recovery mail is captured by the local mail UI printed by
`supabase status`. Do not use real personal mailboxes for local tests. After
changing `config.jsonc` or a template, restart with:

```bash
supabase stop
supabase start
```

Apply the committed migrations to the local database as usual. The Auth settings
do not change the schema contract in `docs/schema.md`; the existing
`on_auth_user_created` trigger still creates one private profile per Auth user.

## Email/password account lifecycle

### Signup and verification

1. The app calls `signUp` with email, password and an exact `redirectTo` from the
   allowlist. The generic response must not reveal whether the address was
   already registered.
2. Auth sends **Confirm your CareerPathMate email**. The account cannot sign in
   until the address is confirmed.
3. The confirmation callback is exchanged only once. Expired, already-used,
   malformed or untrusted redirect links must show a generic retry state and
   offer resend; they must not create a session.
4. Resend is allowed after `max_frequency` (60 seconds locally). Repeated sends
   consume the project email rate limit and may return a throttling response.

### Password recovery

1. `resetPasswordForEmail` sends **Reset your CareerPathMate password** using the
   same exact redirect allowlist.
2. The recovery callback creates a short-lived recovery session used only to set
   a new password. The old password remains valid until the new one is saved.
3. Expired/replayed recovery links and links for another redirect URL are
   rejected. The app must not echo tokens or email addresses in logs.
4. Changing the password while signed in requires a recent session or
   reauthentication, and the current password where Auth requires it.

### Supported credential changes

| Change | Support | Requirements |
| --- | --- | --- |
| Password change | Yes | Recent/reauthenticated session; current password where required; new password meets `minimum_password_length`. |
| Email change | Yes | Confirmation from both the old and new address (`double_confirm_changes`). Neither address is trusted until confirmed. |
| Add a password to a Google-created account | Yes | Authenticated `updateUser({ password })`; verify e-mail identity creation in staging before release. |
| Link Google to an existing email account | Yes, authenticated only | Existing account must sign in first, then manual `linkIdentity`; see the linking rules below. |
| Unlink an identity | Yes | User must be signed in and keep at least one other identity. |
| Automatic merge by matching email | **Not allowed as proof** | See the hosted limitation below. |

Account deletion, export and sign-out UX belong to #70 and #68; this document
only defines when Auth considers a credential verified.

## Redirect allowlists and Android OAuth

Use **exact** URLs. Never use `*`, broad scheme prefixes or an HTTP callback in
production. A browser/deep link that is not on the project allowlist must be
rejected by Supabase Auth even if it has a valid token.

### Redirect values by environment

| Environment | Site URL | Exact app redirects |
| --- | --- | --- |
| Local | `http://127.0.0.1:3000` | `careerpathmate://auth-callback`, `http://127.0.0.1:3000` |
| Staging | `https://replace-with-staging-web-url.invalid` | `careerpathmate-staging://auth-callback`, `https://replace-with-staging-web-url.invalid/auth/callback` |
| Production | `https://replace-with-production-web-url.invalid` | `careerpathmate://auth-callback`, `https://replace-with-production-web-url.invalid/auth/callback` |

The custom schemes are the intended contract for the Android Auth screen in
#68. If the Android manifest registers a different scheme or host, the operator
must update both the manifest and the exact allowlist together, and must not
add both old and new values "just in case". Keep staging and production lists
disjoint.

### Google Cloud clients

Create/verify these in the Google Cloud project that owns the OAuth consent
screen. The values below are requirements, not credentials or confirmed
registrations:

1. **Android client for debug builds**
   - Package name: `com.yohai.careerpathmate`
   - SHA-1: `SUPABASE_AUTH_ANDROID_DEBUG_CERT_SHA1`
   - No client secret.
2. **Android client for release builds**
   - Package name: `com.yohai.careerpathmate`
   - SHA-1: `SUPABASE_AUTH_ANDROID_RELEASE_CERT_SHA1`
   - The release certificate must be the same one that signs the Play/release
     build. Do not use a locally generated throwaway release key for staging
     acceptance.
3. **Web application client**
   - Authorized redirect URI:
     `https://<project-ref>.supabase.co/auth/v1/callback`
   - Its client ID and **secret** are entered only in the Supabase Google
     provider settings. The secret is not shipped in the app.

Obtain the fingerprints from the actual signing configuration, for example with
`./gradlew signingReport` in an authorized signing environment. Record the
release fingerprint through the operator secret process; do not commit a
keystore, password or unverified placeholder as if it were the real value.

The Android app never receives the Google web client secret. It receives the
Supabase URL/anon key and starts the provider flow; Supabase performs the code
exchange with Google.

## Trusted account linking

An email address is a lookup hint, **never proof of account ownership**.

### Required behavior

1. A user who wants to add Google to an existing CareerPathMate account must
   first authenticate to that existing account with email/password or password
   recovery.
2. The app requires a recent session or reauthentication, then calls
   `linkIdentity({ provider: "google" })` with PKCE. The link attempt is bound to
   that authenticated session.
3. Only after Google's callback succeeds may the account have both an email
   identity and a Google identity. Both then resolve to the **same** Supabase
   user ID.
4. Never call `linkIdentity` from an unauthenticated callback, never merge users
   through a service-role/admin API based only on equal email, and never create a
   separate app-level "merged account" table.
5. Do not log identity tokens, authorization codes, link URLs or full email
   addresses. Identity/provider metadata may be logged only as a provider name
   and success/failure category.

### Matching email does not merge accounts

`enable_manual_linking` allows an authenticated user to link an identity. It does
**not** by itself disable Supabase's automatic provider linking. Hosted Supabase
Auth can attach a new provider identity to an existing user when the provider
reports a verified email. That is provider-side behavior, and repository
configuration cannot guarantee "matching email alone never merges accounts".

Before claiming the #69 acceptance criterion, the operator must verify the
staging project's actual automatic-linking behavior:

- If the provider can be isolated in its own linking domain (for example with a
  hosted equivalent of
  `GOTRUE_EXPERIMENTAL_PROVIDER_LINKING_DOMAINS=google=google`), a Google
  first-sign-in with an existing account's email must **not** attach to that
  account.
- If the hosted project only supports automatic email linking, treat this as an
  external blocker. Do not describe Google's verified email as "proof of the
  existing account". Escalate to Supabase support or redesign the sign-in
  ordering before release.

Repository tests can assert that the linking contract is documented and manual
linking is enabled, but they cannot emulate hosted GoTrue automatic linking.
That verification requires an authorized staging project.

### Verification scenarios

Run these against staging with two controlled mailboxes and a release-signed
build once #68 is available:

1. Email/password account A is confirmed; Google account using the same verified
   email must either stay separate or require an explicit authenticated link.
2. Sign in to A, reauthenticate, link Google, and confirm both identities list
   under one user ID and one profile.
3. Try linking from a stale/expired session and from an unauthenticated deep
   link; both must fail without changing identities.
4. Replay confirmation, recovery and email-change links; all must fail safely.
5. Unlink Google only after another identity exists; the last identity cannot be
   unlinked.

## Email templates and SMTP

The HTML bodies are in `supabase/auth/templates/`. Local GoTrue reads them via
`content_path`; hosted Supabase requires copying the subject/body into the
project's Email Templates settings or applying an equivalent private config.
Template changes are not a substitute for a staging send test.

| Template | Subject | Primary variable |
| --- | --- | --- |
| Invite | You are invited to CareerPathMate | `{{ .ConfirmationURL }}` |
| Confirmation | Confirm your CareerPathMate email | `{{ .ConfirmationURL }}` |
| Recovery | Reset your CareerPathMate password | `{{ .ConfirmationURL }}` |
| Magic link | Your CareerPathMate sign-in link | `{{ .ConfirmationURL }}` |
| Email change | Confirm your new CareerPathMate email | `{{ .ConfirmationURL }}` |
| Reauthentication | Your CareerPathMate verification code | `{{ .Token }}` |

Templates must stay self-contained: no tracking pixels, remote images, analytics
or links to untrusted domains. Do not add secrets, user job content or support
addresses that are not controlled by the project.

### Hosted SMTP

For staging and production separately:

1. Use an SMTP provider/domain controlled by the project owner and verify the
   sending domain (SPF, DKIM, DMARC as required by the provider).
2. Set host, port, username, sender address and sender name in Supabase.
3. Supply the SMTP password/API key from the dashboard's secret field or an
   approved secret manager. Never put it in `.env.*.example`, a commit, CI log or
   Android resource.
4. Send test confirmation, recovery and email-change messages to a mailbox owned
   by the operator. Check spam placement, link host, redirect target and expiry.
5. Keep staging and production SMTP credentials and sender identities distinct.
   A shared mailbox is acceptable only if the operator explicitly owns it and
   logging/retention rules are understood.

If SMTP is not configured, do not treat the built-in rate-limited mailer as
production delivery.

## Rate limits

`supabase/config.jsonc` uses these baseline limits. The hosted reference
fragments raise `email_sent` modestly for staging/production; tune only with
delivery and abuse evidence.

| Setting | Local | Staging | Production | Scope |
| --- | --- | --- | --- | --- |
| `email_sent` | 30/hour | 60/hour | 100/hour | Project-wide confirmation, recovery and email-change sends. |
| `sign_in_sign_ups` | 30 | 30 | 30 | Sign-up/sign-in requests per five minutes per IP. |
| `token_verifications` | 30 | 30 | 30 | OTP/magic-link/link verification attempts per five minutes per IP. |
| `token_refresh` | 150 | 150 | 150 | Session refreshes per five minutes per IP. |
| `sms_sent` | 0 | 0 | 0 | SMS is not a supported credential. |
| `anonymous_users` | 0 | 0 | 0 | Anonymous sign-ins are disabled. |
| `web3` | 0 | 0 | 0 | Web3 is not supported. |
| `email.max_frequency` | 60s | 60s | 60s | Minimum gap between confirmation/recovery sends to one address. |

Recovery is protected by both `email_sent` and `token_verifications`. Throttling
responses must be generic: do not reveal whether an address exists. A 429 must
not be retried in a tight loop.

## Hosted provisioning checklist

With authorized access, for each environment independently:

1. Create/confirm the project, its ref, public URL and anon key. Record secrets
   outside git.
2. Set the exact site URL and redirect allowlist from the table above. Remove
   any stale or wildcard entries.
3. Enable the Email provider, require confirmations, enable double confirmation
   for email changes, enable secure password change/reauthentication, and set
   the minimum password length.
4. Enable manual linking. Verify automatic provider linking behavior and resolve
   the limitation described above before release.
5. Configure the Google provider with the web client ID/secret and verify the
   Supabase callback in Google Cloud.
6. Register both Android debug and release OAuth clients with the exact package
   and real fingerprints.
7. Configure SMTP, sender identity and domain authentication; install all six
   templates.
8. Apply the rate limits and `max_frequency`.
9. Create two controlled accounts and run the verification scenarios above plus
   the two-account/two-device checks in
   [../../docs/staging-verification.md](../../docs/staging-verification.md).
10. Record what was tested, by whom and when, without recording secrets or
    personal email content.

## Repository checks

```bash
./scripts/test-supabase-auth-config.sh
DATABASE_URL=postgresql://postgres:postgres@127.0.0.1:5432/careerpathmate_test \
  ./scripts/test-supabase-sql.sh
./gradlew test
```

The Auth config check is also invoked by `scripts/test-supabase-sql.sh`, so CI
runs it before the SQL suite. It verifies the public settings, template paths,
environment separation, placeholder-only secrets and tracked-file boundaries. It
does not contact Supabase, Google, SMTP or any hosted project.

## What remains external for #69

No hosted project, Google client, SMTP account or credential was created or
changed by this repository work. The following cannot be completed without
authorized access:

1. Apply the staging/production Auth, Google, SMTP and rate-limit settings.
2. Provide real project refs, URLs, anon keys, OAuth client secrets, SMTP
   credentials and certificate fingerprints through the approved secret process.
3. Confirm the exact Android custom schemes once #68 registers them.
4. Prove automatic-linking behavior and resolve any hosted limitation.
5. Run signup, verification, recovery, Google sign-in, email change, linking,
   expiry/replay and release-signed staging checks.
6. Record the staging results and only then close #69.
