package dev.apna.financial;

class Problem extends RuntimeException {
    final int status;
    final String code;

    Problem(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    static Problem missing() {
        return new Problem(404, "NOT_FOUND", "Resource not found.");
    }

    static Problem unavailable() {
        return new Problem(503, "UNAVAILABLE", "Retry later.");
    }

    static Problem invalid() {
        return new Problem(422, "INVALID_PAYMENT", "Check the payment fields and operation key.");
    }
}
