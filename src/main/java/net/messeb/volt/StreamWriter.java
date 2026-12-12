package net.messeb.volt;

import java.io.OutputStream;

/**
 * Writes a streamed response body, see {@link Context#stream(StreamWriter, String)}.
 *
 * <p>The writer runs once, on the request's thread, after the status and headers are
 * sent. Call {@link OutputStream#flush()} to push what was written so far to the client.
 * The stream is valid only until this method returns. If this method throws, the
 * connection is closed without ending the body, so the client can tell the response was
 * cut off.
 */
@FunctionalInterface
public interface StreamWriter {
    void write(OutputStream output) throws Exception;
}
