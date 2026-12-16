package io.github.esuhail.duel.web;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.esuhail.duel.matchmaking.MatchmakingService;
import io.github.esuhail.duel.referee.MatchRegistry;
import io.github.esuhail.duel.ws.SessionRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Plain unit test with mocks: the controller's logic, not Spring wiring (that's covered by the integration tests). */
class HealthControllerTest {
    final JdbcClient db = mock(JdbcClient.class, RETURNS_DEEP_STUBS);
    final MockMvc mvc = MockMvcBuilders.standaloneSetup(new HealthController(db, mock(SessionRegistry.class),
            mock(MatchRegistry.class), mock(MatchmakingService.class))).build();

    @Test
    void okWhenDatabaseAnswers() throws Exception {
        when(db.sql(anyString()).query(Integer.class).single()).thenReturn(1);
        mvc.perform(get("/health")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.activeMatches").value(0));
    }

    @Test
    void unavailableWhenDatabaseIsDown() throws Exception {
        when(db.sql(anyString()).query(Integer.class).single()).thenThrow(new RuntimeException("connection refused"));
        mvc.perform(get("/health")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.database").value("down"));
    }
}
