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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Asking a headless server started from a settings file to stop. */
class HeadlessStopTest {
  @TempDir Path dir;

  private final ByteArrayOutputStream out = new ByteArrayOutputStream();
  private final ByteArrayOutputStream err = new ByteArrayOutputStream();

  private Path settings() {
    return dir.resolve("server-settings.json");
  }

  private int stop(Duration timeout) throws Exception {
    return HeadlessStop.stop(
        settings(),
        timeout,
        new PrintStream(out, true, StandardCharsets.UTF_8),
        new PrintStream(err, true, StandardCharsets.UTF_8));
  }

  private Properties lockFileContent() throws IOException {
    var details = new Properties();
    details.load(new StringReader(Files.readString(HeadlessStop.lockFile(settings()))));
    return details;
  }

  /** Sends a stop request carrying the given token straight to the port; returns the answer. */
  private String request(int port, String token) throws IOException {
    try (var socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
      socket.setSoTimeout(5000);
      socket.getOutputStream().write((token + "\n").getBytes(StandardCharsets.UTF_8));
      socket.getOutputStream().flush();
      return new BufferedReader(
              new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
          .readLine();
    }
  }

  @Test
  void theArgumentNamesTheSettingsFile() {
    assertEquals(
        Optional.of("a b.json"),
        HeadlessStop.stopArgument(new String[] {"-headless-stop:\"a b.json\""}));
    assertEquals(
        Optional.of("x.json"), HeadlessStop.stopArgument(new String[] {"--headless-stop=x.json"}));
    assertEquals(Optional.of(""), HeadlessStop.stopArgument(new String[] {"-headless-stop"}));
    assertEquals(Optional.empty(), HeadlessStop.stopArgument(new String[] {"-headless:x.json"}));
    assertEquals(
        Optional.empty(), HeadlessSettings.headlessArgument(new String[] {"-headless-stop:x"}));
  }

  @Test
  void withoutASettingsFileTheCommandSaysWhatIsMissing() {
    int code =
        HeadlessStop.run(
            new String[] {"-headless-stop"},
            new PrintStream(out, true, StandardCharsets.UTF_8),
            new PrintStream(err, true, StandardCharsets.UTF_8));
    assertEquals(HeadlessStop.FAILED, code);
    assertTrue(err.toString(StandardCharsets.UTF_8).contains("settings file"));
  }

  @Test
  void stoppingWhenNoServerIsRunningSaysSo() throws Exception {
    assertEquals(HeadlessStop.NONE_RUNNING, stop(Duration.ofSeconds(5)));
    assertTrue(err.toString(StandardCharsets.UTF_8).contains("No server is running"));
  }

  @Test
  void aLockFileLeftByAServerThatEndedDoesNotCount() throws Exception {
    HeadlessStop.claim(settings()).close();
    assertTrue(Files.exists(HeadlessStop.lockFile(settings())));

    assertEquals(HeadlessStop.NONE_RUNNING, stop(Duration.ofSeconds(5)));
    HeadlessStop.claim(settings()).close();
  }

  @Test
  void aRunningServerIsAskedToStopAndTheCommandWaitsUntilItHas() throws Exception {
    var claim = HeadlessStop.claim(settings());
    var stops = new AtomicInteger();
    claim.watch(
        () -> {
          // Stand-in for the server's stop: the lock goes when the process ends.
          stops.incrementAndGet();
          try {
            claim.close();
          } catch (IOException e) {
            throw new UncheckedIOException(e);
          }
        });

    assertEquals(
        HeadlessStop.STOPPED, stop(Duration.ofSeconds(30)), err.toString(StandardCharsets.UTF_8));
    assertEquals(1, stops.get());
    assertTrue(out.toString(StandardCharsets.UTF_8).contains("The server has stopped"));
  }

  @Test
  void aServerThatDoesNotStopInTimeIsReported() throws Exception {
    try (var claim = HeadlessStop.claim(settings())) {
      claim.watch(() -> {});
      assertEquals(HeadlessStop.FAILED, stop(Duration.ofSeconds(1)));
      assertTrue(err.toString(StandardCharsets.UTF_8).contains("still running"));
    }
  }

  @Test
  void aRequestWithTheWrongTokenIsRefusedAndTheServerKeepsRunning() throws Exception {
    try (var claim = HeadlessStop.claim(settings())) {
      var stops = new AtomicInteger();
      claim.watch(stops::incrementAndGet);
      String token = lockFileContent().getProperty("token");

      assertEquals(HeadlessStop.REFUSED, request(claim.port(), "0".repeat(token.length())));
      assertEquals(HeadlessStop.REFUSED, request(claim.port(), ""));
      assertEquals(0, stops.get());
      assertFalse(HeadlessStop.isFree(HeadlessStop.lockFile(settings())));

      // The listener is still there, and only the first accepted request stops the server.
      assertEquals(HeadlessStop.ACCEPTED, request(claim.port(), token));
      assertEquals(HeadlessStop.ACCEPTED, request(claim.port(), token));
      assertEquals(1, stops.get());
    }
  }

  @Test
  void theLockFileSaysHowToReachTheServerAndOnlyItsOwnerCanReadIt() throws Exception {
    String firstToken;
    try (var claim = HeadlessStop.claim(settings())) {
      // Read while the lock is held: the locked byte is past the content.
      var details = lockFileContent();
      assertEquals(String.valueOf(claim.port()), details.getProperty("port"));
      firstToken = details.getProperty("token");
      assertEquals(64, firstToken.length(), firstToken);

      var view =
          Files.getFileAttributeView(
              HeadlessStop.lockFile(settings()), PosixFileAttributeView.class);
      if (view != null) {
        assertEquals(
            PosixFilePermissions.fromString("rw-------"), view.readAttributes().permissions());
      }
    }
    try (var claim = HeadlessStop.claim(settings())) {
      assertNotEquals(firstToken, lockFileContent().getProperty("token"), "a new token each start");
    }
  }

  @Test
  void aSecondServerCannotStartFromTheSameSettingsFile() throws Exception {
    try (var claim = HeadlessStop.claim(settings())) {
      var e = assertThrows(IllegalStateException.class, () -> HeadlessStop.claim(settings()));
      assertTrue(e.getMessage().contains("already running"), e.getMessage());
    }
    // Once the first has gone, the file can be used again.
    HeadlessStop.claim(settings()).close();
  }
}
