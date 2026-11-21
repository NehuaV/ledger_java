package io.github.nehuav.ledger.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.nehuav.ledger.application.IdempotencyConflictException;
import io.github.nehuav.ledger.application.LedgerService;
import io.github.nehuav.ledger.application.PostedTransaction;
import io.github.nehuav.ledger.domain.InsufficientFundsException;
import io.github.nehuav.ledger.domain.Money;
import io.github.nehuav.ledger.support.Concurrent;
import io.github.nehuav.ledger.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

class IdempotencyTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    LedgerService ledger;

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    @Test
    void missingKeyIsBadRequestOnAllMoneyEndpoints() throws Exception {
        UUID a = ledger.createAccount("CHF").id();
        for (String path : new String[] {"/accounts/" + a + "/deposits", "/accounts/" + a + "/withdrawals"}) {
            mvc.perform(post(path)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"amount\":1,\"currency\":\"CHF\"}"))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post("/transfers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fromAccountId\":\"%s\",\"toAccountId\":\"%s\",\"amount\":1,\"currency\":\"CHF\"}"
                                .formatted(a, a)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void sameKeySamePayloadIsAppliedOnceAndReplayed() throws Exception {
        UUID a = ledger.createAccount("CHF").id();
        String k = key();
        String path = "/accounts/" + a + "/deposits";
        String body = "{\"amount\":100,\"currency\":\"CHF\"}";

        String first = mvc.perform(post(path)
                        .header("Idempotency-Key", k)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "false"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String second = mvc.perform(post(path)
                        .header("Idempotency-Key", k)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(second).isEqualTo(first);
        assertThat(ledger.getAccount(a).balance()).isEqualTo(100);
        assertThat(count("SELECT count(*) FROM transactions")).isEqualTo(1);
    }

    @Test
    void sameKeyDifferentPayloadIsUnprocessable() throws Exception {
        UUID a = ledger.createAccount("CHF").id();
        String k = key();
        String path = "/accounts/" + a + "/deposits";
        mvc.perform(post(path)
                        .header("Idempotency-Key", k)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100,\"currency\":\"CHF\"}"))
                .andExpect(status().isOk());
        mvc.perform(post(path)
                        .header("Idempotency-Key", k)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":101,\"currency\":\"CHF\"}"))
                .andExpect(status().isUnprocessableContent());
        assertThat(ledger.getAccount(a).balance()).isEqualTo(100);
    }

    @Test
    void sameKeyOnDifferentEndpointIsUnprocessable() throws Exception {
        UUID a = ledger.createAccount("CHF").id();
        String k = key();
        mvc.perform(post("/accounts/" + a + "/deposits")
                        .header("Idempotency-Key", k)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100,\"currency\":\"CHF\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/accounts/" + a + "/withdrawals")
                        .header("Idempotency-Key", k)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100,\"currency\":\"CHF\"}"))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void sameKeyAcrossDifferentClientsIsIsolated() throws Exception {
        UUID a = ledger.createAccount("CHF").id();
        String sharedKey = "order-1";
        String path = "/accounts/" + a + "/deposits";

        mvc.perform(post(path)
                        .header("X-Client-Id", "merchant-alpha")
                        .header("Idempotency-Key", sharedKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":100,\"currency\":\"CHF\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "false"));

        mvc.perform(post(path)
                        .header("X-Client-Id", "merchant-beta")
                        .header("Idempotency-Key", sharedKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":250,\"currency\":\"CHF\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "false"));

        assertThat(ledger.getAccount(a).balance()).isEqualTo(350);
    }

    @Test
    void rejectedRequestDoesNotBurnTheKey() throws Exception {
        UUID a = ledger.createAccount("CHF").id();
        UUID b = ledger.createAccount("CHF").id();
        String k = key();
        String body =
                "{\"fromAccountId\":\"%s\",\"toAccountId\":\"%s\",\"amount\":50,\"currency\":\"CHF\"}".formatted(a, b);
        mvc.perform(post("/transfers")
                        .header("Idempotency-Key", k)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isConflict());
        assertThat(count("SELECT count(*) FROM transactions")).isZero();

        ledger.deposit(a, Money.of(100, "CHF"), key());
        mvc.perform(post("/transfers")
                        .header("Idempotency-Key", k)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type", is("TRANSFER")));
        assertThat(ledger.getAccount(b).balance()).isEqualTo(50);
    }

    @Test
    void fiftySimultaneousRequestsWithTheSameKeyProduceExactlyOneTransaction() throws Exception {
        UUID a = ledger.createAccount("CHF").id();
        UUID b = ledger.createAccount("CHF").id();
        ledger.deposit(a, Money.of(1_000, "CHF"), key());
        String k = key();
        long before = count("SELECT count(*) FROM transactions");

        var results = Concurrent.run(50, i -> () -> ledger.transfer(a, b, Money.of(100, "CHF"), k));

        assertThat(results).allMatch(Concurrent.Outcome::ok);
        assertThat(results.stream().map(r -> r.value().transaction().id()).distinct())
                .hasSize(1);
        assertThat(results.stream()
                        .map(Concurrent.Outcome::value)
                        .filter(PostedTransaction::replayed)
                        .count())
                .isEqualTo(49);
        assertThat(count("SELECT count(*) FROM transactions") - before).isEqualTo(1);
        assertThat(ledger.getAccount(a).balance()).isEqualTo(900);
        assertThat(ledger.getAccount(b).balance()).isEqualTo(100);
    }

    @Test
    void concurrentSameKeyWithDifferentPayloadsAppliesOnlyOne() throws Exception {
        UUID a = ledger.createAccount("CHF").id();
        UUID b = ledger.createAccount("CHF").id();
        ledger.deposit(a, Money.of(1_000, "CHF"), key());
        String k = key();

        var results = Concurrent.run(20, i -> () -> ledger.transfer(a, b, Money.of(10 + (i % 2), "CHF"), k));

        long ok = results.stream().filter(Concurrent.Outcome::ok).count();
        long conflicts = results.stream()
                .filter(r -> r.error() instanceof IdempotencyConflictException)
                .count();
        assertThat(ok + conflicts).isEqualTo(20);
        assertThat(ok).isEqualTo(10L);
        assertThat(count("SELECT count(*) FROM transactions WHERE type = 'TRANSFER'"))
                .isEqualTo(1);
        assertThat(results.stream().filter(r -> r.error() instanceof InsufficientFundsException))
                .isEmpty();
    }
}
