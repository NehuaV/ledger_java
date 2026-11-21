package io.github.nehuav.ledger.api;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.nehuav.ledger.application.LedgerService;
import io.github.nehuav.ledger.domain.Money;
import io.github.nehuav.ledger.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

class TransferApiTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    LedgerService ledger;

    private ResultActions transfer(UUID from, UUID to, long amount, String currency) throws Exception {
        return mvc.perform(post("/transfers")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fromAccountId\":\"%s\",\"toAccountId\":\"%s\",\"amount\":%d,\"currency\":\"%s\"}"
                        .formatted(from, to, amount, currency)));
    }

    @Test
    void transferMovesMoneyAndWritesBalancedEntries() throws Exception {
        UUID a = ledger.createAccount("CHF").id();
        UUID b = ledger.createAccount("CHF").id();
        ledger.deposit(a, Money.of(500, "CHF"), UUID.randomUUID().toString());

        transfer(a, b, 200, "CHF")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries", hasSize(2)))
                .andExpect(jsonPath("$.entries[0].amount", is(-200)))
                .andExpect(jsonPath("$.entries[1].amount", is(200)));

        mvc.perform(get("/accounts/" + a)).andExpect(jsonPath("$.balance", is(300)));
        mvc.perform(get("/accounts/" + b)).andExpect(jsonPath("$.balance", is(200)));
    }

    @Test
    void settlementAccountCannotBeUsedAsTransferSourceOrDestination() throws Exception {
        UUID customer = ledger.createAccount("CHF").id();
        ledger.deposit(customer, Money.of(500, "CHF"), UUID.randomUUID().toString());
        UUID chfSettlement = jdbc.sql("SELECT id FROM accounts WHERE currency='CHF' AND allow_negative")
                .query(UUID.class)
                .single();

        transfer(chfSettlement, customer, 1_000_000, "CHF").andExpect(status().isBadRequest());
        transfer(customer, chfSettlement, 100, "CHF").andExpect(status().isBadRequest());
        mvc.perform(get("/accounts/" + customer)).andExpect(jsonPath("$.balance", is(500)));
    }

    @Test
    void insufficientFundsIsConflictAndChangesNothing() throws Exception {
        UUID a = ledger.createAccount("CHF").id();
        UUID b = ledger.createAccount("CHF").id();
        transfer(a, b, 1, "CHF").andExpect(status().isConflict());
        mvc.perform(get("/accounts/" + b + "/entries")).andExpect(jsonPath("$.entries", hasSize(0)));
    }

    @Test
    void selfTransferIsRejected() throws Exception {
        UUID a = ledger.createAccount("CHF").id();
        ledger.deposit(a, Money.of(500, "CHF"), UUID.randomUUID().toString());
        transfer(a, a, 10, "CHF").andExpect(status().isBadRequest());
        mvc.perform(get("/accounts/" + a)).andExpect(jsonPath("$.balance", is(500)));
    }

    @Test
    void crossCurrencyTransferIsRejected() throws Exception {
        UUID chf = ledger.createAccount("CHF").id();
        UUID eur = ledger.createAccount("EUR").id();
        ledger.deposit(chf, Money.of(500, "CHF"), UUID.randomUUID().toString());
        transfer(chf, eur, 10, "CHF").andExpect(status().isBadRequest());
    }

    @Test
    void unknownAccountIsNotFound() throws Exception {
        UUID a = ledger.createAccount("CHF").id();
        transfer(a, UUID.randomUUID(), 10, "CHF").andExpect(status().isNotFound());
    }
}
