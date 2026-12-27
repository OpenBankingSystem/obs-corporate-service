package ua.obs.corporate.application.idempotency;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RecordedMutationTest {
    @Test
    void modifyingSourceArraysCannotCorruptAStoredReceipt() {
        byte[] fingerprint = {1, 2, 3};
        byte[] response = {4, 5, 6};
        RecordedMutation receipt = new RecordedMutation(fingerprint, response);

        fingerprint[0] = 9;
        response[0] = 9;

        assertThat(receipt.fingerprint()).containsExactly(1, 2, 3);
        assertThat(receipt.response()).containsExactly(4, 5, 6);
    }

    @Test
    void modifyingReturnedArraysCannotCorruptLaterReplays() {
        RecordedMutation receipt = new RecordedMutation(new byte[]{1, 2, 3}, new byte[]{4, 5, 6});

        receipt.fingerprint()[0] = 9;
        receipt.response()[0] = 9;

        assertThat(receipt.fingerprint()).containsExactly(1, 2, 3);
        assertThat(receipt.response()).containsExactly(4, 5, 6);
    }
}
