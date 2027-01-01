package it.betfaces.web.api;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ApiJsonTest {

    @Test
    void whatTheParserItselfRefusesIsABadRequest() {
        String deep = "[".repeat(3_000);
        assertTrue(ApiJson.placeBet("{\"key\":" + deep).isEmpty());
        assertTrue(ApiJson.claim("{\"kind\":" + deep).isEmpty());
        assertTrue(ApiJson.placeBet("{\"key\":\"k\",\"picks\":[],\"stake\":1e99999999999}").isEmpty());
        assertTrue(ApiJson.placeBet("{\"key\":\"k\",\"picks\":[{\"matchId\":\"0-1\",\"selection\":\"HOME\","
                + "\"odds\":1e99999999999}],\"stake\":1}").isEmpty());
    }
}
