package com.webvideoplayer.player.lan;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.apache.coyote.CloseNowException;

import java.io.IOException;

/**
 * Stops sending once the device has been disconnected. A movie is one long response, so checking
 * only when a request arrives would let it play on.
 */
class DeviceResponse extends HttpServletResponseWrapper {

    private final DeviceAccess.Device device;
    private ServletOutputStream guarded;
    private boolean cutOff;

    DeviceResponse(HttpServletResponse response, DeviceAccess.Device device) {
        super(response);
        this.device = device;
    }

    /** Whoever was writing may have swallowed the error; this closes the connection all the same. */
    void closeIfCutOff() throws IOException {
        if (cutOff) {
            throw new CloseNowException("The device was disconnected");
        }
    }

    @Override
    public ServletOutputStream getOutputStream() throws IOException {
        if (guarded == null) {
            guarded = new GuardedStream(super.getOutputStream());
        }
        return guarded;
    }

    private final class GuardedStream extends ServletOutputStream {

        private final ServletOutputStream out;

        GuardedStream(ServletOutputStream out) {
            this.out = out;
        }

        private void check() throws IOException {
            if (!device.stillConnected()) {
                cutOff = true;
                throw new CloseNowException("The device was disconnected");
            }
        }

        @Override
        public void write(int b) throws IOException {
            check();
            out.write(b);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            check();
            out.write(bytes, offset, length);
        }

        @Override
        public void flush() throws IOException {
            out.flush();
        }

        @Override
        public void close() throws IOException {
            out.close();
        }

        @Override
        public boolean isReady() {
            return out.isReady();
        }

        @Override
        public void setWriteListener(WriteListener listener) {
            out.setWriteListener(listener);
        }
    }
}
