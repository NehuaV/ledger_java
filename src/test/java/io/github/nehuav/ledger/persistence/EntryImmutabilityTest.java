package io.github.nehuav.ledger.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.nehuav.ledger.application.LedgerService;
import io.github.nehuav.ledger.domain.Money;
import io.github.nehuav.ledger.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

class EntryImmutabilityTest extends IntegrationTest {

    @Autowired
    LedgerService ledger;

    @Test
    void updatingAnEntryFails() {
        UUID a = ledger.createAccount("CHF").id();
        ledger.deposit(a, Money.of(100, "CHF"), UUID.randomUUID().toString());

        assertThatThrownBy(
                        () -> jdbc.sql("UPDATE entries SET amount = amount + 1").update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("immutable");
    }

    @Test
    void deletingAnEntryFails() {
        UUID a = ledger.createAccount("CHF").id();
        ledger.deposit(a, Money.of(100, "CHF"), UUID.randomUUID().toString());

        assertThatThrownBy(() -> jdbc.sql("DELETE FROM entries").update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("immutable");
        assertThat(jdbc.sql("SELECT count(*) FROM entries").query(Long.class).single())
                .isEqualTo(2L);
    }
}
