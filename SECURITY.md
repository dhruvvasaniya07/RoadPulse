# Security and privacy

Use private reporting channels controlled by the repository owner. A verified privacy mailbox is pending. Never attach credentials, videos, coordinates or account records to public issues.

- The Android API origin is fixed to HTTPS. Cleartext and automatic redirects are disabled for API calls. Android uses platform certificate validation. Only the launcher activity is intentionally exported by application code. Debug dependencies add exported test and preview activities. WorkManager and ProfileInstaller contribute system-facing components.
- Tokens reside in private SharedPreferences without additional encryption. Backups are disabled and transfer exclusions are set. A compromised device or a debuggable build can expose local data. Use synthetic data for testing.
- Local recordings contain video and location. New files are separated by account ID from the signed token. Only the backend authenticates that token. Legacy unowned recordings remain on disk and are excluded from automatic upload. Server deletion does not erase phone recordings. Sign-out does not revoke an already issued token or reliably stop a request already sent.
- The consent gate uses a cached version and refreshes on entry. Offline clients can temporarily miss a server change. The backend checks the current version before accepting uploads. Coordinate any notice revision and re-consent with the server owner.
- Map tile requests disclose the viewed area and network address to a third party. Community points may indirectly reveal travel patterns. Review retention, disclosure and deletion policy before inviting users.
- Keep the signing key, API secret, database, journals, snapshots, model files and backups outside source control. Restrict access to temporary files. Enforce request limits at the proxy and monitor failed jobs and disk use.
- The privacy processor can miss objects, especially with the weaker Haar fallback. Exceptions and missing detectors trigger full-image blur when privacy processing is enabled. Never assume perfect anonymization. Review samples before sharing.
- Production release requires review of model rights, dependencies, app signing, privacy wording and the real contact. See [Ultralytics licensing](https://www.ultralytics.com/license).
