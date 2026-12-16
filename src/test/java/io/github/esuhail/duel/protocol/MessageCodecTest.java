package io.github.esuhail.duel.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.esuhail.duel.protocol.MessageCodec.BadMessage;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MessageCodecTest {
    final ObjectMapper json = new ObjectMapper();
    final MessageCodec codec = new MessageCodec(json);

    @Test
    void decodesEveryClientType() throws Exception {
        assertInstanceOf(ClientMessage.QueueJoin.class, codec.decode("{\"type\":\"queueJoin\"}"));
        assertInstanceOf(ClientMessage.QueueLeave.class, codec.decode("{\"type\":\"queueLeave\"}"));
        assertInstanceOf(ClientMessage.Ready.class, codec.decode("{\"type\":\"ready\"}"));
        assertInstanceOf(ClientMessage.Quit.class, codec.decode("{\"type\":\"quit\"}"));
        assertEquals(new ClientMessage.Ping(5), codec.decode("{\"type\":\"ping\",\"t0\":5}"));
        var a = (ClientMessage.Answer) codec.decode("{\"type\":\"answer\",\"round\":2,\"attempt\":1,\"payload\":{\"value\":12}}");
        assertEquals(2, a.round());
        assertEquals(1, a.attempt());
        assertEquals(12, a.payload().get("value").asInt());
    }

    @Test
    void rejectsMalformedMessages() {
        assertCode("bad_json", "{nope");
        assertCode("bad_shape", "[1,2]");
        assertCode("bad_shape", "{\"t\":\"ping\"}");
        assertCode("unknown_type", "{\"type\":\"giveMeElo\"}");
        assertCode("bad_shape", "{\"type\":\"answer\",\"round\":\"1\",\"attempt\":0,\"payload\":{}}");
        assertCode("bad_shape", "{\"type\":\"answer\",\"round\":1.5,\"attempt\":0,\"payload\":{}}");
        assertCode("bad_shape", "{\"type\":\"answer\",\"round\":0,\"attempt\":0,\"payload\":{}}");
        assertCode("bad_shape", "{\"type\":\"answer\",\"round\":1,\"attempt\":0,\"payload\":5}");
        assertCode("bad_shape", "{\"type\":\"ping\"}");
        assertCode("too_large", "{\"type\":\"ping\",\"pad\":\"" + "x".repeat(5000) + "\"}");
    }

    @Test
    void encodesWithTypeField() throws Exception {
        JsonNode n = json.readTree(codec.encode(new ServerMessage.RoundResult(1, 0, "math",
                Map.of("you", 9, "opponent", 7), "you", Map.of("you", 1, "opponent", 0))));
        assertEquals("roundResult", n.get("type").asText());
        assertEquals(9, n.get("scores").get("you").asInt());
        assertEquals("error", json.readTree(codec.encode(new ServerMessage.Error("x", "y"))).get("type").asText());
    }

    private void assertCode(String code, String text) {
        BadMessage e = assertThrows(BadMessage.class, () -> codec.decode(text));
        assertEquals(code, e.code(), text);
    }
}
