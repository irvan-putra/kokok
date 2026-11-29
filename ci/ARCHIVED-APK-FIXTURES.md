# Archived APK fixtures

Only one current release is published per app. Historical upgrade proofs cannot download removed release assets and must not substitute the current APK for both sides.

The manual workflow asks for HTTPS archived-APK URLs and exact SHA-256 values. Use the actual historical bytes matching the proof script, not a newly rebuilt APK with a different signer or version. The fetch helper rejects missing inputs and mismatched hashes before installation. Kokok additionally pins the historical hash inside its proof scripts. These scripts remain historical evidence tests, not proof of upgrading from every prior version.

An archive URL may be readable in workflow logs. Use only non-secret fixture locations. No private app data belongs in these fixtures. If the original APK is unavailable, the historical proof cannot be rerun; leaving it unrun is more accurate than claiming a same-version install is an upgrade test.
