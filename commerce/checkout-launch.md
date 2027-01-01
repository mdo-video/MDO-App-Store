# Checkout launch review — draft, not deployed

The production kill switch remains off. This branch is an implementation for
review, not legal advice or a deployable live-sales configuration. It includes
server-side explicit consent, a versioned snapshot of the accepted product,
price and disclosures, and a session-protected downloadable text confirmation.

## Release prerequisites

- Review final seller identity and contact information, tax treatment and total
  price, product-specific descriptions, Android requirements, functionality,
  licence terms, update policy, consumer withdrawal and remedies, and privacy.
  Obtain the merchant's approval before publication. Keep the profile outside
  the public repository.
- Implement and test delivery of the contractual confirmation on a durable
  medium to the buyer (for example via a verified transactional email
  mechanism). The current protected text download alone is not represented as a
  fully implemented durable-delivery process. Provide a fiscal-document process
  as required; this confirmation is not an invoice.
- Review recovery, refund, tax, privacy, retention and consumer-support
  procedures. Check both single-app and bundle purchases. Previously created
  pending orders without a snapshot cannot be captured by this implementation.
- Back up D1, then apply the additive
  `migrations/0002_checkout_disclosures.sql` to the appropriate environment.
  Use the module-aware Worker deployment procedure; do not paste just worker.mjs
  into a single-file editor. Test against a separate sandbox configuration and
  separately verify production APK storage and download authorization.
- Do not set `CONTRACT_CONFIRMATION_READY=true` unless the actual delivery
  mechanism and launch review are complete. Do not set
  `LIVE_PAYMENTS_ENABLED=true` or enable commerce in the app catalog until the
  merchant explicitly approves launch.

## Environment profile

`CHECKOUT_POLICY_JSON` is an owner-reviewed JSON string, not a public source
file. Required keys: schema (1), ownerReviewed (true only after review),
version, sellerName, sellerAddress, sellerFiscalId, supportEmail, terms, privacy,
withdrawal, compatibility, taxNotice, delivery. All text must be final and
accurate. Sandbox uses a clearly fictitious profile. Never use sandbox data or
placeholder wording for real sales.

Every new order records the quoted total and versioned legal text before a
PayPal order is created. Price/terms changes require the user to revisit the
page; an existing pending order retains its original price and disclosures.
Receipt access requires the same authenticated-by-possession session token
or recovery token. No tokens or PayPal credentials appear in the receipt.
The existing payment verification, refund denial and production APK gating are
preserved. Payment confirmation delivery and fiscal processing remain TODOs.

Run: `node --test commerce/tests/worker.test.mjs`.
