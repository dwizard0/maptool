/*
 * This software Copyright by the RPTools.net development team, and
 * licensed under the Affero GPL Version 3 or, at your option, any later
 * version.
 *
 * MapTool Source Code is distributed in the hope that it will be
 * useful, but WITHOUT ANY WARRANTY; without even the implied warranty
 * of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 *
 * You should have received a copy of the GNU Affero General Public
 * License * along with this source Code.  If not, please visit
 * <https://www.gnu.org/licenses/> and specifically the Affero license
 * text at <https://www.gnu.org/licenses/agpl.html>.
 */
package net.rptools.maptool.server;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Stopping a headless server that was started from a settings file, with {@code
 * -headless-stop:<settings file>}.
 *
 * <p>Ctrl+C, a signal or a service manager stop a server cleanly, with a final save. A server
 * started through MapTool's own launcher on Windows has none of these: the launcher is a windowed
 * program without a console, and the server ignores Windows close requests. So a server started
 * from a settings file can also be asked to stop by another run of MapTool, through {@code
 * <settings file>.lock} beside the settings file:
 *
 * <ul>
 *   <li>The server holds an operating-system lock on the file for as long as it runs. The lock
 *       covers a single byte far past the end of the file, so the rest of the file can still be
 *       read while it is held, including on Windows, where a locked region cannot be read by other
 *       processes. The operating system releases the lock however the server ends, so a crashed
 *       server never leaves a stale lock, and the file itself is left in place.
 *   <li>The file says which loopback port the server listens on for a stop request, and the token a
 *       request must carry. It is readable by its owner only where the file system supports that,
 *       so other accounts on the machine cannot stop the server.
 * </ul>
 *
 * <p>Holding the lock also stops a second server from being started from the same settings file.
 */
public final class HeadlessStop {
  /** The command-line argument: {@code -headless-stop:<settings file>}. */
  public static final String ARGUMENT = "-headless-stop";

  /** Exit code: the server has stopped. */
  static final int STOPPED = 0;

  /** Exit code: no server is running from the settings file. */
  static final int NONE_RUNNING = 1;

  /** Exit code: the command was wrong, the request failed, or the server did not stop in time. */
  static final int FAILED = 2;

  /** The locked byte; far past any content, so the content stays readable. */
  static final long LOCK_POSITION = 1L << 40;

  /** What the server answers to a stop request with the right token. */
  static final String ACCEPTED = "stopping";

  /** What the server answers to a stop request with the wrong token. */
  static final String REFUSED = "refused";

  /** How long the stop command waits by default; a large campaign's final save takes a while. */
  private static final Duration DEFAULT_TIMEOUT = Duration.ofMinutes(5);

  /** How long either side waits for the other on the stop connection. */
  private static final int CONNECTION_TIMEOUT_MILLIS = 5000;

  private HeadlessStop() {}

  /**
   * Whether the command line asks to stop a server.
   *
   * @param args the program arguments
   * @return empty if it does not; otherwise the settings file named, or an empty string if none is
   */
  public static Optional<String> stopArgument(String[] args) {
    for (String arg : args) {
      if (arg.equals(ARGUMENT) || arg.equals("-" + ARGUMENT)) {
        return Optional.of("");
      }
      for (String prefix : List.of(ARGUMENT + ":", ARGUMENT + "=", "-" + ARGUMENT + "=")) {
        if (arg.startsWith(prefix)) {
          return Optional.of(HeadlessSettings.stripQuotes(arg.substring(prefix.length())));
        }
      }
    }
    return Optional.empty();
  }

  static Path lockFile(Path settings) {
    return settings.resolveSibling(settings.getFileName() + ".lock");
  }

  /**
   * Claims a settings file for a server about to start: locks {@code <settings file>.lock} for the
   * life of the process, opens the loopback port for stop requests, and writes the port and a new
   * token into the lock file.
   *
   * @param settings the settings file the server is started from
   * @return the claim; keep it referenced for as long as the server runs
   * @throws IllegalStateException if a server started from this settings file is already running
   * @throws IOException if the lock file or the port cannot be set up
   */
  static Claim claim(Path settings) throws IOException {
    Path lockPath = lockFile(settings);
    FileChannel channel =
        FileChannel.open(
            lockPath, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE);
    FileLock lock;
    try {
      lock = channel.tryLock(LOCK_POSITION, 1, false);
    } catch (OverlappingFileLockException e) {
      lock = null;
    } catch (IOException e) {
      channel.close();
      throw e;
    }
    if (lock == null) {
      channel.close();
      throw new IllegalStateException(
          "A server started from "
              + settings
              + " is already running ("
              + lockPath
              + " is locked). Stop it first with "
              + ARGUMENT
              + ":"
              + settings);
    }
    ServerSocket socket = null;
    try {
      ownerOnly(lockPath);
      socket = new ServerSocket();
      socket.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
      byte[] tokenBytes = new byte[32];
      new SecureRandom().nextBytes(tokenBytes);
      String token = HexFormat.of().formatHex(tokenBytes);
      String content =
          "# Written by the MapTool headless server running from "
              + settings.getFileName()
              + "\nport="
              + socket.getLocalPort()
              + "\ntoken="
              + token
              + "\n";
      channel.truncate(0);
      channel.write(ByteBuffer.wrap(content.getBytes(StandardCharsets.UTF_8)), 0);
      channel.force(true);
      return new Claim(channel, socket, token);
    } catch (IOException | RuntimeException e) {
      if (socket != null) {
        socket.close();
      }
      channel.close();
      throw e;
    }
  }

  /** Makes a file readable and writable by its owner only, where the file system supports it. */
  private static void ownerOnly(Path file) throws IOException {
    var view = Files.getFileAttributeView(file, PosixFileAttributeView.class);
    if (view != null) {
      view.setPermissions(PosixFilePermissions.fromString("rw-------"));
    }
  }

  /** A running server's hold on its settings file. */
  static final class Claim implements AutoCloseable {
    private final FileChannel channel;
    private final ServerSocket socket;
    private final byte[] token;
    private final AtomicBoolean stopped = new AtomicBoolean();

    private Claim(FileChannel channel, ServerSocket socket, String token) {
      this.channel = channel;
      this.socket = socket;
      this.token = token.getBytes(StandardCharsets.UTF_8);
    }

    /** The loopback port stop requests are made on. */
    int port() {
      return socket.getLocalPort();
    }

    /**
     * Starts listening for a stop request.
     *
     * @param onStop what to do when a request with the right token arrives; called at most once, on
     *     the listening thread
     */
    void watch(Runnable onStop) {
      Thread listener = new Thread(() -> listen(onStop), "headless-stop-listener");
      listener.setDaemon(true);
      listener.start();
    }

    private void listen(Runnable onStop) {
      // Not a static Logger: the server claims its settings file, and the stop command runs,
      // before logging is set up.
      Logger log = LogManager.getLogger(HeadlessStop.class);
      while (!socket.isClosed()) {
        try (Socket client = socket.accept()) {
          client.setSoTimeout(CONNECTION_TIMEOUT_MILLIS);
          var reader =
              new BufferedReader(
                  new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
          String line = reader.readLine();
          boolean accepted =
              line != null
                  && MessageDigest.isEqual(token, line.trim().getBytes(StandardCharsets.UTF_8));
          OutputStream out = client.getOutputStream();
          out.write(((accepted ? ACCEPTED : REFUSED) + "\n").getBytes(StandardCharsets.UTF_8));
          out.flush();
          if (!accepted) {
            log.warn("Refused a stop request that did not carry this server's token");
            continue;
          }
        } catch (SocketException e) {
          if (socket.isClosed()) {
            return;
          }
          log.warn("Stop request connection failed", e);
          continue;
        } catch (IOException e) {
          log.warn("Stop request connection failed", e);
          continue;
        }
        if (stopped.compareAndSet(false, true)) {
          onStop.run();
        }
      }
    }

    /** Stops listening and releases the lock. A server never needs to: exiting does both. */
    @Override
    public void close() throws IOException {
      socket.close();
      channel.close();
    }
  }

  /**
   * The stop command: asks the server started from the named settings file to stop, waits until it
   * has, and exits with {@value #STOPPED} if it stopped, {@value #NONE_RUNNING} if no server was
   * running, and {@value #FAILED} if the command was wrong, the request failed or the server did
   * not stop in time. It writes no log file, so it never rotates the server's.
   *
   * @param args the program arguments, holding {@code -headless-stop:<settings file>}
   */
  public static void main(String[] args) {
    System.exit(run(args, System.out, System.err));
  }

  static int run(String[] args, PrintStream out, PrintStream err) {
    String name = stopArgument(args).orElse("");
    if (name.isBlank()) {
      err.println("Name the server's settings file: " + ARGUMENT + ":<settings file>");
      return FAILED;
    }
    Duration timeout =
        Duration.ofSeconds(Long.getLong("maptool.stopTimeoutSeconds", DEFAULT_TIMEOUT.toSeconds()));
    try {
      return stop(Path.of(name).toAbsolutePath(), timeout, out, err);
    } catch (IOException e) {
      err.println("Could not ask the server to stop: " + e);
      return FAILED;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      err.println("Interrupted while waiting for the server to stop");
      return FAILED;
    }
  }

  static int stop(Path settings, Duration timeout, PrintStream out, PrintStream err)
      throws IOException, InterruptedException {
    Path lockPath = lockFile(settings);
    if (isFree(lockPath)) {
      err.println("No server is running from " + settings);
      return NONE_RUNNING;
    }
    var details = new Properties();
    try (var in = Files.newBufferedReader(lockPath, StandardCharsets.UTF_8)) {
      details.load(in);
    }
    String port = details.getProperty("port");
    String token = details.getProperty("token");
    if (port == null || token == null) {
      err.println(
          lockPath + " does not say how to reach the server; it may be a different version");
      return FAILED;
    }
    String answer;
    try (var socket = new Socket()) {
      socket.connect(
          new InetSocketAddress(InetAddress.getLoopbackAddress(), Integer.parseInt(port.trim())),
          CONNECTION_TIMEOUT_MILLIS);
      socket.setSoTimeout(CONNECTION_TIMEOUT_MILLIS);
      socket.getOutputStream().write((token.trim() + "\n").getBytes(StandardCharsets.UTF_8));
      socket.getOutputStream().flush();
      answer =
          new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
              .readLine();
    } catch (NumberFormatException e) {
      err.println(lockPath + " names an invalid port: " + port);
      return FAILED;
    }
    if (!ACCEPTED.equals(answer)) {
      err.println("The server refused the stop request");
      return FAILED;
    }
    out.println("Asked the server running from " + settings + " to stop; waiting for it to save");
    long deadline = System.nanoTime() + timeout.toNanos();
    while (System.nanoTime() < deadline) {
      Thread.sleep(250);
      if (isFree(lockPath)) {
        out.println("The server has stopped");
        return STOPPED;
      }
    }
    err.println(
        "The server is still running after "
            + timeout.toSeconds()
            + " s. It may still be saving; its log says what it is doing.");
    return FAILED;
  }

  /** Whether nothing holds the lock, that is, no server is running from its settings file. */
  static boolean isFree(Path lockPath) throws IOException {
    try (FileChannel channel = FileChannel.open(lockPath, StandardOpenOption.WRITE)) {
      FileLock lock;
      try {
        lock = channel.tryLock(LOCK_POSITION, 1, false);
      } catch (OverlappingFileLockException e) {
        return false;
      }
      if (lock == null) {
        return false;
      }
      lock.release();
      return true;
    } catch (NoSuchFileException e) {
      return true;
    }
  }
}
