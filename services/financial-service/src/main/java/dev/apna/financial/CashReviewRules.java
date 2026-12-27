package dev.apna.financial;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

final class CashReviewRules {
    private CashReviewRules() {}

    static boolean canDecide(PaymentQueries.Payment payment, UUID actor, FundAccess.Snapshot reviewer,
                             FundAccess.CashPayer payer, Instant now, boolean dispute) {
        if (payment.actor().equals(actor) || payment.cashRecorder().equals(reviewer.membershipId())) return false;
        boolean vice = "VICE_ADMIN".equals(reviewer.role());
        boolean isPayer = payment.membership().equals(reviewer.membershipId());
        if (payer.offline()) {
            return "ADMIN".equals(payment.cashRecorderRole()) ? vice : "ADMIN".equals(reviewer.role());
        }
        if (payment.cashRecorder().equals(payment.membership())) return vice && !isPayer;
        if (isPayer) return true;
        // Full elapsed days from recording, independent of when cash was received.
        return !dispute && vice && !now.isBefore(payment.recordedAt().toInstant().plus(Duration.ofDays(7)));
    }
}
