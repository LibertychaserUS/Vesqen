-- A full refund or dispute can arrive before the payment has been assigned a code.
CREATE TABLE activation_payment_revocations (
    payment_intent TEXT PRIMARY KEY,
    revoked_at INTEGER NOT NULL,
    revoke_reason TEXT NOT NULL CHECK(revoke_reason IN ('refund', 'dispute'))
) STRICT;

-- Preserve the first recorded payment revocation. Manual leak revocations are code-specific.
INSERT INTO activation_payment_revocations(payment_intent, revoked_at, revoke_reason)
SELECT payment_intent, revoked_at, revoke_reason
FROM activation_codes
WHERE payment_intent IS NOT NULL AND revoke_reason IN ('refund', 'dispute')
ORDER BY revoked_at, key_id, serial
ON CONFLICT(payment_intent) DO NOTHING;

-- Older fulfillment could assign a code after another code for this payment was revoked.
UPDATE activation_codes
SET (revoked_at, revoke_reason) = (
    SELECT revoked_at, revoke_reason
    FROM activation_payment_revocations
    WHERE payment_intent = activation_codes.payment_intent
)
WHERE revoked_at IS NULL
    AND payment_intent IN (SELECT payment_intent FROM activation_payment_revocations);
