package io.github.nehuav.ledger.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.nehuav.ledger.application.LedgerService;
import io.github.nehuav.ledger.support.IntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

class AccountApiTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    LedgerService ledger;

    private String createAccount(String currency) throws Exception {
        String location = mvc.perform(post("/accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currency\":\"" + currency + "\"}"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getHeader("Location");
        assertThat(location).isNotNull();
        return location.substring(location.lastIndexOf('/') + 1);
    }

    private void money(String path, long amount, String currency, int expectedStatus) throws Exception {
        mvc.perform(post(path)
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":" + amount + ",\"currency\":\"" + currency + "\"}"))
                .andExpect(status().is(expectedStatus));
    }

    @Test
    void depositAndWithdrawUpdateBalanceAndHistory() throws Exception {
        String id = createAccount("CHF");
        money("/accounts/" + id + "/deposits", 1000, "CHF", 200);
        money("/accounts/" + id + "/withdrawals", 400, "CHF", 200);

        mvc.perform(get("/accounts/" + id)).andExpect(status().isOk()).andExpect(jsonPath("$.balance", is(600)));
        mvc.perform(get("/accounts/" + id + "/entries"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries", hasSize(2)))
                .andExpect(jsonPath("$.entries[0].amount", is(-400)))
                .andExpect(jsonPath("$.entries[1].amount", is(1000)));
    }

    @Test
    void settlementAccountMirrorsCustomerMovementsAndIsHiddenFromPublicGet() throws Exception {
        String id = createAccount("EUR");
        money("/accounts/" + id + "/deposits", 250, "EUR", 200);
        assertThat(ledger.getSettlementBalance("EUR")).isEqualTo(-250L);

        UUID settlementId = jdbc.sql("SELECT id FROM accounts WHERE currency='EUR' AND allow_negative")
                .query(UUID.class)
                .single();
        mvc.perform(get("/accounts/" + settlementId)).andExpect(status().isNotFound());
        mvc.perform(get("/accounts/" + settlementId + "/entries")).andExpect(status().isNotFound());
    }

    @Test
    void directDepositOrWithdrawOnSettlementAccountIsRejected() throws Exception {
        UUID chfSettlement = jdbc.sql("SELECT id FROM accounts WHERE currency='CHF' AND allow_negative")
                .query(UUID.class)
                .single();
        money("/accounts/" + chfSettlement + "/deposits", 100, "CHF", 400);
        money("/accounts/" + chfSettlement + "/withdrawals", 100, "CHF", 400);
    }

    @Test
    void balanceOverflowReturnsBadRequestInsteadOfServerError() throws Exception {
        String id = createAccount("CHF");
        money("/accounts/" + id + "/deposits", Long.MAX_VALUE, "CHF", 200);
        money("/accounts/" + id + "/deposits", 1, "CHF", 400);
        mvc.perform(get("/accounts/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance", is(Long.MAX_VALUE)));
    }

    @Test
    void overdraftIsRejectedWithConflict() throws Exception {
        String id = createAccount("CHF");
        money("/accounts/" + id + "/deposits", 100, "CHF", 200);
        money("/accounts/" + id + "/withdrawals", 101, "CHF", 409);
        mvc.perform(get("/accounts/" + id)).andExpect(jsonPath("$.balance", is(100)));
    }

    @Test
    void currencyMismatchIsBadRequest() throws Exception {
        String id = createAccount("CHF");
        money("/accounts/" + id + "/deposits", 100, "EUR", 400);
    }

    @Test
    void unknownAccountIsNotFound() throws Exception {
        mvc.perform(get("/accounts/" + UUID.randomUUID())).andExpect(status().isNotFound());
        money("/accounts/" + UUID.randomUUID() + "/deposits", 100, "CHF", 404);
    }

    @Test
    void validationRejectsNonPositiveAmountAndIncludesFieldDetails() throws Exception {
        String id = createAccount("CHF");
        mvc.perform(post("/accounts/" + id + "/deposits")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":0,\"currency\":\"CHF\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fields.amount", not(emptyOrNullString())));
        money("/accounts/" + id + "/deposits", -5, "CHF", 400);
        mvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON).content("{\"currency\":\"chf\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON).content("{\"currency\":\"JPY\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void historySupportsKeysetPaginationWithoutTrailingEmptyPage() throws Exception {
        String id = createAccount("CHF");
        money("/accounts/" + id + "/deposits", 100, "CHF", 200);
        money("/accounts/" + id + "/deposits", 200, "CHF", 200);
        money("/accounts/" + id + "/deposits", 300, "CHF", 200);
        money("/accounts/" + id + "/deposits", 400, "CHF", 200);

        String firstPage = mvc.perform(get("/accounts/" + id + "/entries").param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries", hasSize(2)))
                .andExpect(jsonPath("$.entries[0].amount", is(400)))
                .andExpect(jsonPath("$.entries[1].amount", is(300)))
                .andExpect(jsonPath("$.nextBeforeId", not(nullValue())))
                .andReturn()
                .getResponse()
                .getContentAsString();

        String cursor = firstPage.replaceAll(".*\"nextBeforeId\":(\\d+).*", "$1");

        mvc.perform(get("/accounts/" + id + "/entries").param("limit", "2").param("beforeId", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries", hasSize(2)))
                .andExpect(jsonPath("$.entries[0].amount", is(200)))
                .andExpect(jsonPath("$.entries[1].amount", is(100)))
                .andExpect(jsonPath("$.nextBeforeId", nullValue()));

        mvc.perform(get("/accounts/" + id + "/entries").param("beforeId", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void malformedJsonAndInvalidParametersReturnProblemDetail() throws Exception {
        String id = createAccount("CHF");

        mvc.perform(post("/accounts").contentType(MediaType.APPLICATION_JSON).content("{bad"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.detail", is("malformed request body")));

        mvc.perform(get("/accounts/not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status", is(400)));

        mvc.perform(get("/accounts/" + id + "/entries").param("beforeId", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status", is(400)));
    }

    @Test
    void correlationHeaderIsPropagatedOrSanitizedWhenInvalid() throws Exception {
        String id = createAccount("CHF");
        String uuidPattern = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

        mvc.perform(get("/accounts/" + id).header("X-Request-Id", "req-abc_123.45"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-Id", "req-abc_123.45"));

        mvc.perform(get("/accounts/" + id))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-Id", matchesPattern(uuidPattern)));

        for (String unsafe : new String[] {"bad\nINFO forged", "bad space", "a".repeat(65)}) {
            mvc.perform(get("/accounts/" + id).header("X-Request-Id", unsafe))
                    .andExpect(status().isOk())
                    .andExpect(header().string("X-Request-Id", matchesPattern(uuidPattern)));
        }
    }
}
