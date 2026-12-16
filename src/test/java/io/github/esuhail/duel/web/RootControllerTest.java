package io.github.esuhail.duel.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class RootControllerTest {
    final MockMvc mvc = MockMvcBuilders.standaloneSetup(new RootController()).build();

    @Test
    void rootRedirectsToTheGame() throws Exception {
        mvc.perform(get("/")).andExpect(status().isFound())
                .andExpect(header().string("Location", "https://playduel.github.io/#/ranked"));
    }
}
