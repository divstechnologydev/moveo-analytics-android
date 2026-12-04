package one.moveo.androidlib;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;

/**
 * A local address at which a connection attempt is left waiting: a listening socket that never
 * accepts, with its queue of pending connections already full. It stands in for a Dolphin that
 * cannot be reached in time.
 */
final class UnconnectableServer implements Closeable {
    private static final int MAX_FILLERS = 64;
    private static final int PROBE_TIMEOUT_MS = 250;

    private final ServerSocket listener;
    private final List<Socket> fillers;

    private UnconnectableServer(ServerSocket listener, List<Socket> fillers) {
        this.listener = listener;
        this.fillers = fillers;
    }

    /**
     * Returns null when this machine's network stack does not leave connections to a full queue
     * waiting, in which case the behaviour cannot be shown here.
     */
    static UnconnectableServer open() throws IOException {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        ServerSocket listener = new ServerSocket(0, 1, loopback);
        List<Socket> fillers = new ArrayList<>();
        UnconnectableServer server = new UnconnectableServer(listener, fillers);
        InetSocketAddress address = new InetSocketAddress(loopback, listener.getLocalPort());
        try {
            while (fillers.size() < MAX_FILLERS) {
                Socket filler = new Socket();
                fillers.add(filler);
                try {
                    filler.connect(address, PROBE_TIMEOUT_MS);
                } catch (SocketTimeoutException queueIsFull) {
                    return server;
                }
            }
        } catch (IOException refused) {
            // Falls through to report that the behaviour cannot be shown.
        }
        server.close();
        return null;
    }

    String baseUrl() {
        return "http://" + listener.getInetAddress().getHostAddress() + ":" + listener.getLocalPort();
    }

    @Override
    public void close() throws IOException {
        for (Socket filler : fillers) {
            filler.close();
        }
        listener.close();
    }
}
