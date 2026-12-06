package net.messeb.volt;

import java.util.Map;

/**
 * A {@code 406 Not Acceptable} error for when {@link Context#accepts(String...)} finds no
 * acceptable media type. It carries {@code Vary: Accept}, so caches keep it apart from
 * the responses negotiated for other {@code Accept} values.
 */
public final class NotAcceptable extends HttpException {
    /** Creates the error with the message {@code not acceptable}. */
    public NotAcceptable() {
        super(406, "not acceptable", Map.of("Vary", "Accept"));
    }
}
