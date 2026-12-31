# MDO Commerce · PayPal
Server-side checkout for the Android MDO Store. The production Worker is deployed, but **real payments remain disabled** until owner-approved launch.
The existing Store continues to browse paid products, with installation locked.
No account credentials, payment tokens, or APKs belong in this public repository.

## Behaviour
- The backend compares the current owner-managed `tools/catalog_policy.json` with verified
  catalog metadata. The browser sends the package, never the trusted amount.
- PayPal Orders v2 creates and captures a single EUR purchase. A license is issued only
  after independently reading the completed order and matching the merchant, reference,
  exact amount, currency and capture status. The database binds the order to the browser
  session and prevents duplicate purchases of that package in the same session.
- The opaque, 256-bit recovery code reopens existing purchases on a replacement device.
  It is a bearer credential; keep it private. There is no email/account-based recovery yet.
- Each download rechecks capture status with PayPal, including refund status, then streams
  the exact current object from a private R2 bucket. There are no public R2 URLs.
- Sandbox cannot return real APKs, even if an R2 production bucket is accidentally bound.
  The sandbox/live databases and buckets must nevertheless be separate.
- A downloaded Android APK can still be copied. Distribution gating alone is not
  DRM or an app-side license check. No signed license is embedded in Booth yet.
- Hidden/removed products are not sold or delivered through checkout until the owner
  restores their catalog visibility; an existing purchase record is still retained.
- Refund/dispute automation, accounting/tax/consumer disclosures and a separate admin
  sales interface need production review. Capture status is checked before each download;
  no webhook-based dispute feed is implemented.

## Pricing and bundles
- Individual one-time prices are maintained in `tools/catalog_policy.json` and synchronized with the public catalog.
- `tools/commerce-pricing.json` defines the Booth Suite offer and planned subscription prices. The suite is one EUR 44.99 order with three immutable component entitlements (Booth Camera, Booth Control and Booth Tablet). It is only offered while all components have matching visible paid catalog entries and the bundle is discounted. Existing orders retain their originally quoted price. Previous individual purchases are not credited toward a suite purchase.
- The web storefront links the bundle from each Booth app; the Android store still shows each app separately and opens its official storefront page.
- The Plus/Pro monthly and annual rates are planning configuration only; subscriptions are disabled. App-level feature entitlements, PayPal recurring billing, webhook processing, cancellation and renewal remain to be implemented.

## Test
`node --test commerce/tests/worker.test.mjs` (Node 22+ with node:sqlite).
These are isolated mocks, not a live PayPal transaction.

## Sandbox setup
One-time setup in the owner's Cloudflare and PayPal Developer accounts:
1. Create a PayPal sandbox REST app and sandbox merchant account.
2. With Wrangler authenticated as the owner, create a **separate** sandbox D1 database and
   private R2 bucket. Do not enable r2.dev public access or custom public domains.
3. Copy `wrangler.example.toml` to an ignored `wrangler.toml`, set actual database ID,
   worker origin, merchant ID. Apply `wrangler d1 execute mdo-commerce-sandbox --remote --file=schema.sql`.
4. Set `PAYPAL_CLIENT_ID` and `PAYPAL_CLIENT_SECRET` with `wrangler secret put` in the
   Worker project; never paste credentials into chat or public source. Deploy with `wrangler deploy`.
5. Test success, cancel, declined, replay, recovery and refund with sandbox buyer accounts.
   Never use a real payment account or real APKs in the sandbox.

## Production cutover (only after test and owner approval)
1. Use distinct live credentials, merchant ID, private D1/R2 and a live Worker origin.
   Keep `LIVE_PAYMENTS_ENABLED=false` (or absent) while staging. The worker refuses all live checkout and license routes unless the server-side value is exactly the string `true`, even when credentials and bindings are present. Do not flip the sandbox deployment live. Only set `LIVE_PAYMENTS_ENABLED=true` as part of the approved production cutover after completing the steps below; a rollback to `false` also temporarily disables existing license downloads and recovery.
2. Stage signed APKs into the private R2 bucket using
   `python3 tools/upload-paid.py --catalog catalog-v2.json --sku PACKAGE --apk SIGNED_FILE --bucket YOUR_PRIVATE_BUCKET`.
   It validates the exact catalog bytes and SHA-256 before uploading.
3. Move Booth source/releases to private distribution in a coordinated migration. The existing
   public GitHub release assets, repository and any existing direct copies are not protected
   by the Store UI. Preserve signing keys, metadata, icons and package IDs; move future signed
   release artifacts directly into the private bucket; ensure the catalog stops depending on
   public paid APKs before removing the old releases.
4. Configure the production checkout origin in the Store catalog and publish the Store update.
   Test as a new user and as an existing Booth user; do not remove previously accessible
   releases until the replacement update/distribution paths work. A private CDN alone cannot
   revoke prior APK copies; Booth app-side licensing is a separate planned change.
5. Provide purchase terms, privacy, refund and tax information before enabling sales.

## Automated paid APK staging
The workflow **Stage verified paid APKs** starts with a dry run on changes to its
source. It obtains the paid APK metadata from the verified catalog, matches it
to a stable release by artifact name, digest and size, verifies the Android
package/version/signing certificate again, and never uses the placeholder
download link in the public catalog. The production catalog now reads paid APKs from explicitly mapped private sources.

To authorize uploads, configure only a bucket-scoped R2 Object Read & Write
credential for the private EU bucket `mdo-paid-apks-live` as Actions secrets
`MDO_R2_ACCESS_KEY_ID` and `MDO_R2_SECRET_ACCESS_KEY`, together with
`MDO_R2_ACCOUNT_ID`. Never use an account-wide admin key. Run the workflow
manually with `apply=true` after the dry run has passed. Newly staged objects
are read back and hashed; existing immutable keys are never overwritten.
The 8 GB bucket ceiling prevents unbounded growth, but this is not a guarantee
of zero Cloudflare charges. The workflow never deletes objects.

After a successful upload, set the repository variable
`MDO_R2_AUTOMATION_ENABLED=true` to stage missing APKs after successful
catalog publication. The workflow never enables checkout, modifies PayPal
credentials, or makes the bucket public. Keep live payments disabled until
merchant verification, end-to-end sandbox testing and launch requirements
are complete.

## Private-source migration (enabled as of 2026-12-31)

The production launch needs an inventory of historical public paid APK links,
not just a private copy of the current APKs. Do not remove any release asset
until the protected replacement is verified; do not make public Pages or the
free Store unavailable.

The opt-in `MDO_PRIVATE_APK_SOURCES_ENABLED=true` switches paid source reads
to the explicit map in `tools/paid_release_sources.py`. The catalog's logical
repository, package, signing checks and R2 immutable object keys are unchanged.
The read-only fine-grained GitHub credential `MDO_APK_SOURCE_TOKEN` must be
scoped to the mapped private repos only (Contents: read). Keep it out of the
client, public source and workflow logs. Both catalog and R2 staging refuse
an unconfirmed public source in private mode. In the absence of the opt-in,
existing catalog and staging behavior is unchanged.

Migration sequence (retain this checklist for future paid apps):
1. Archive the historical paid APKs, confirm retention and private access.
   Paid-only repos can become private if the owner agrees; Rifornimento and
   the mixed MDO App Store keep their public Pages / free Store distribution.
2. Create private release sources for Rifornimento and MDO AI, move their
   release-publishing paths, and verify exact original package/version/digest
   and signer. Never publish the paid MDO AI APK in the public Store release.
3. Configure the scoped read-only credential; verify private repositories and
   the authenticated catalog build plus staging. The existing public release
   catalog must remain available, with locked URL placeholders for paid apps.
4. Only after owner authorization and verified backups, close historical public
   APK downloads and verify unauthenticated access fails. Confirm all future
   release workflows publish paid binaries exclusively to protected sources.
5. Keep `LIVE_PAYMENTS_ENABLED=false` through migration and end-to-end testing.
   Enable live sales only after launch review, terms and license/download checks.

The reader change does not itself migrate assets, edit repository visibility,
create credentials, or enable sales.

For the two mixed public repositories, use `tools/archive_public_paid_apks.py`
and `tools/archive-private-template.yml` in the corresponding **private**
archive repositories. Their built-in GitHub Actions token writes only to that
repository; no separate archival credential is needed. The script inventories
or copies historical assets, verifies source download SHA-256 and length against
GitHub metadata, verifies the destination's uploaded digest, and never modifies
the source releases. The MDO AI archive also preserves historical Conti and
Trading duplicates previously present in public Store releases, under distinct
legacy tags. Free Store, Accantona and Jarvis APKs are not touched.


## Operational status — 2026-12-31

- The private release sources and paid R2 staging pipeline are enabled. All 14
  currently visible paid apps have been staged and read-back verified. Historical
  paid releases have been retained in private archives; free Store releases and
  public sites remain available.
- The independent Conti and Trading release jobs have their original app-specific
  signing secrets. Their temporary signing-transfer credential was revoked and
  removed; the one-time transfer job is disabled. Never replace an existing
  app's signer or release an APK when the original key is missing.
- The scoped GitHub reader and the two private APK publisher tokens expire on
  2027-03-31. Renew them with the same restricted permissions before expiration;
  do not broaden them or put credentials in the client or public source.
- The catalog is generated on a ten-minute schedule (GitHub may delay scheduled
  runs); staging follows successful publication. Purchase availability is checked
  against the protected APK object before creating an order.
- The production Worker is configured for live PayPal but the live payment gate
  and Store checkout link remain off. Six commerce tests exercise simulated
  payment, license, recovery, refund and bundle behavior; these do not constitute
  a captured real payment.
- Before activating: owner must approve finalized seller/customer information,
  purchase conditions, privacy, refund/withdrawal handling, and receipt/contract
  confirmation; verify checkout and delivery end-to-end. Enable the Worker and
  catalog checkout link only after that launch review. Subscriptions remain off.
- Private distribution does not prevent redistribution of previously downloaded
  APKs; app-side entitlement enforcement is a separate project.
