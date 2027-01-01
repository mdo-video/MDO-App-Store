# Checkout launch review — draft, not deployed

The production kill switch remains off. This branch is an implementation for
review, not legal advice or a deployable live-sales configuration. It includes
server-side explicit consent, a versioned snapshot of the accepted product,
price and disclosures, a session-protected downloadable text confirmation,
and a durable email outbox with Resend API integration.

## Release prerequisites

- Review final seller identity and contact information, tax treatment and total
  price, product-specific descriptions, Android requirements, functionality,
  licence terms, update policy, consumer withdrawal and remedies, and privacy.
  Obtain the merchant's approval before publication. Keep the profile outside
  the public repository.
- Configure and verify the transactional sender and test delivery of the
  full contractual confirmation to an authorized mailbox. Both the text
  confirmation and the email outbox are implemented, but an actual production
  delivery/bounce test, vendor and privacy review, and support workflow are
  required. Provider acceptance is not proof of inbox delivery; monitor
  bounces and address failed deliveries. Provide a fiscal-document process
  as required; this confirmation is not an invoice.
- Review recovery, refund, tax, privacy, retention and consumer-support
  procedures. Check both single-app and bundle purchases. Previously created
  pending orders without a snapshot cannot be captured by this implementation.
- Back up D1, then apply the additive
  `migrations/0002_checkout_disclosures.sql` and
  `migrations/0003_receipt_outbox.sql` in order to the appropriate environment.
  Use the module-aware Worker deployment procedure; do not paste just worker.mjs
  into a single-file editor. Test against a separate sandbox configuration and
  separately verify production APK storage and download authorization.
- Do not set `CONTRACT_CONFIRMATION_READY=true` unless the actual sender, delivery
  test, Cron Trigger, and launch review are complete. Do not set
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
preserved. The live download is additionally blocked until the confirmation
has been accepted by the sending API. Actual email delivery and fiscal
processing still require setup and review.

## Transactional email setup

Use a verified dedicated sending subdomain, leaving production mailbox MX and
authentication records untouched. Use a Resend sending-only API key restricted
to that domain. Keep `RESEND_API_KEY` in Worker secrets;
`RECEIPT_FROM` is the verified email address without display name.
`RECEIPT_EMAIL_ENABLED` defaults off; turn it on only after setup and an
authorized delivery test. Configure the Worker Cron Trigger for every five
minutes (`*/5 * * * *`) after migration and deployment. The email sending gate
is distinct from the sales gate so already-paid orders can be serviced even
if new sales are subsequently disabled. Do not send customer records to any
service until the merchant has reviewed the provider/privacy obligations.

The recipient comes exclusively from the approved PayPal order and is saved
before capture. Orders whose payer email or expected merchant/price/reference
cannot be verified are not newly captured. The transition to a verified
completed purchase queues the confirmation in the same SQL statement using
the additive trigger. A scheduled run reconciles recently interrupted orders
by reading PayPal only, never creating or capturing an order. It sends due
confirmations, using a per-purchase idempotency key and a database lease.
Retry ambiguity becomes manual review after 22 hours, before the provider's
24-hour idempotency window expires. Keep recoverable failure cases visible
in operations; investigate `needs_review` and bounces, and verify any old
pending orders (automated reconciliation covers seven days). Do not
blindly reset attempts after an ambiguous send.

The database retains the PayPal receipt address and the provider message ID
for operational reconciliation; set and document a suitable retention policy,
restrict database access, and do not log payloads, addresses or credentials.
Provider acceptance is not inbox delivery. The authenticated buyer can
download a copy of the exact accepted contract immediately after the captured
payment has been verified, including while an email attempt is retried.
Sandbox never sends real email or accesses production APKs. Unit tests use
mock responses even when exercising a simulated live configuration.

Run: `node --test commerce/tests/worker.test.mjs`.
