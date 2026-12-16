package io.github.esuhail.duel.protocol;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

/**
 * JSON <-> message objects, with strict validation of everything incoming.
 *
 * Validation is hand-written rather than annotation-driven: the messages are
 * tiny, the rules are specific (e.g. "round is a positive int"), and a bad
 * message must produce one clear error code, not an exception halfway into the
 * match logic. Anything malformed is rejected here, at the edge, so the referee
 * only ever sees well-formed input.
 */
@Component
public class MessageCodec {
    /** Generous for any real answer; small enough that a flood of junk is cheap to reject. */
    public static final int MAX_MESSAGE_CHARS = 4096;

    private final ObjectMapper json;

    public MessageCodec(ObjectMapper json) {
        this.json = json;
    }

    /** Thrown for anything that isn't a valid client message; {@code code} goes back to the client. */
    public static final class BadMessage extends Exception {
        private final String code;

        public BadMessage(String code, String detail) {
            super(detail);
            this.code = code;
        }

        public String code() { return code; }
    }

    public ClientMessage decode(String text) throws BadMessage {
        if (text.length() > MAX_MESSAGE_CHARS) throw new BadMessage("too_large", "message over " + MAX_MESSAGE_CHARS + " chars");
        JsonNode n;
        try {
            n = json.readTree(text);
        } catch (JsonProcessingException e) {
            throw new BadMessage("bad_json", "not valid JSON");
        }
        if (n == null || !n.isObject()) throw new BadMessage("bad_shape", "expected a JSON object");
        JsonNode type = n.get("type");
        if (type == null || !type.isTextual()) throw new BadMessage("bad_shape", "missing string field 'type'");
        return switch (type.asText()) {
            case "queueJoin" -> new ClientMessage.QueueJoin();
            case "queueLeave" -> new ClientMessage.QueueLeave();
            case "ready" -> new ClientMessage.Ready();
            case "quit" -> new ClientMessage.Quit();
            case "ping" -> new ClientMessage.Ping(requireLong(n, "t0"));
            case "answer" -> {
                int round = requireInt(n, "round", 1, 1000);
                int attempt = requireInt(n, "attempt", 0, 1000);
                JsonNode payload = n.get("payload");
                if (payload == null || !payload.isObject()) throw new BadMessage("bad_shape", "answer.payload must be an object");
                yield new ClientMessage.Answer(round, attempt, payload);
            }
            default -> throw new BadMessage("unknown_type", "unknown message type");
        };
    }

    public String encode(ServerMessage msg) {
        ObjectNode node = json.createObjectNode();
        node.put("type", typeName(msg));
        node.setAll((ObjectNode) json.valueToTree(msg));
        try {
            return json.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e); // our own records always serialize
        }
    }

    /** MatchFound -> "matchFound". */
    static String typeName(ServerMessage msg) {
        String simple = msg.getClass().getSimpleName();
        return Character.toLowerCase(simple.charAt(0)) + simple.substring(1);
    }

    private static int requireInt(JsonNode n, String field, int min, int max) throws BadMessage {
        JsonNode v = n.get(field);
        if (v == null || !v.canConvertToInt() || !v.isIntegralNumber()) throw new BadMessage("bad_shape", field + " must be an integer");
        int x = v.asInt();
        if (x < min || x > max) throw new BadMessage("bad_shape", field + " out of range");
        return x;
    }

    private static long requireLong(JsonNode n, String field) throws BadMessage {
        JsonNode v = n.get(field);
        if (v == null || !v.isIntegralNumber() || !v.canConvertToLong()) throw new BadMessage("bad_shape", field + " must be an integer");
        return v.asLong();
    }
}
