# MDO Commerce · PayPal
Server-side checkout for the Android MDO Store. **Not enabled in production** by this commit.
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
download link in the public catalog. It works with the current public release
sources; a separate private-source migration is still required before public
paid APKs can be withdrawn.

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
