package io.github.esuhail.duel.identity;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.esuhail.duel.TestcontainersConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "duel.guests-per-hour-per-ip=3")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
class GuestControllerTest {
    @Autowired MockMvc mvc;
    @Autowired TokenService tokens;
    @Autowired ObjectMapper json;

    @Test
    void createsGuestWithWorkingToken() throws Exception {
        String body = mvc.perform(post("/guest").contentType(MediaType.APPLICATION_JSON).content("{\"nickname\":\"ehsan_1\"}")
                        .with(r -> { r.setRemoteAddr("10.0.0.1"); return r; }))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.nickname").value("ehsan_1"))
                .andExpect(jsonPath("$.rating").value(1000))
                .andReturn().getResponse().getContentAsString();
        JsonNode n = json.readTree(body);
        assertTrue(tokens.verify(n.get("token").asText()).filter(id -> id.playerId() == n.get("playerId").asLong()).isPresent());
    }

    @Test
    void rejectsBadNicknames() throws Exception {
        for (String nick : new String[] {"ab", "<script>", "this_name_is_way_too_long", ""}) {
            mvc.perform(post("/guest").contentType(MediaType.APPLICATION_JSON).content("{\"nickname\":\"" + nick + "\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("bad_nickname"));
        }
    }

    @Test
    void rateLimitsAccountCreationPerIp() throws Exception {
        for (int i = 0; i < 3; i++) {
            mvc.perform(post("/guest").contentType(MediaType.APPLICATION_JSON).content("{\"nickname\":\"spam_" + i + "\"}")
                    .with(r -> { r.setRemoteAddr("10.9.9.9"); return r; })).andExpect(status().isCreated());
        }
        mvc.perform(post("/guest").contentType(MediaType.APPLICATION_JSON).content("{\"nickname\":\"spam_x\"}")
                .with(r -> { r.setRemoteAddr("10.9.9.9"); return r; })).andExpect(status().isTooManyRequests());
    }
}
