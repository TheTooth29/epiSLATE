# Custom Trial deadline protocol (staged)

The activation service owns custom deadlines. This app change is Trial-only through the existing TrialAccess online gate. No expiry is computed locally, no profile/history stores are cleared, no code is reissued, and the installation Keystore alias is unchanged. Offline TrialPolicy still accepts only exact legacy72-hour/seven-day records.

## Negotiation

The challenge must advertise both `build_metadata_version: 1` and `custom_deadline_version: 1`. Otherwise the app retains the exact existing proof-v1/v2 request bytes and JSON fields.

With both supported, the device sends its usual signed `app_build`, `proof_version: 3`, and `trial_capabilities: ["custom-deadline-v1"]`. The canonical message is the existing build-v1 message followed by exactly `\ncapabilities:v1:custom-deadline-v1`. Capability and build fields are therefore bound to the same installation P-256 signature and challenge. Build metadata remains self-reported diagnostics, not device attestation. The server must validate the opt-in, retain old-client responses, and apply its chosen minimum-compatible-build and administrative limits.

## Reply validation

A nonstandard interval requires BOTH per-request custom negotiation and response `deadline_policy: "custom-v1"`. Merely adding that JSON field to an old response cannot enable acceptance. Activated/expiry/server timestamps must be positive integer seconds representable in milliseconds without overflow; expiry must follow activation, and server time cannot precede activation. Known statuses only: active, expired, revoked. Only an active response with a future expiry grants access. Validation completes before any in-memory accepted values are replaced. Failed or malformed status refresh requires connection again; no prior negotiation is inherited.

Exact72-hour and seven-day intervals remain supported without a custom marker for compatibility. Custom responses may themselves be expired or revoked: their deadline does not override the authoritative status or current server time.

## Recovery and installation

Foreground TrialAppGate polls refresh regardless of expired state. Online expiry is not a persisted activation reset; a same-installation authenticated future custom deadline restores ACTIVE after status refresh or app restart, using the existing redeemed flag and Keystore identity. Existing local viewing history is not involved in this protocol.

Published Build18/107119 cannot reach the profile picker while expired: TrialEndedScreen is rendered first and only offers Close. Its profile updater is therefore unavailable to an already-expired installation. A compatible signed APK must be installed manually IN PLACE before testing custom recovery. Do not uninstall, clear data, issue a replacement code, change the package/signing key, or expect the old APK to accept a custom interval.

## Release status and checks

This document/source does not authorize a build, merge, publication, feed/Downloader change, email, or a tester deadline edit. Backend/dashboard work belongs to Trial code management; the owner will perform the selected tester extension personally. Full app CI and in-place expired-to-active TV verification remain necessary after a separately authorized compatible build. Preserve legacy server/client fallback during rollout.
