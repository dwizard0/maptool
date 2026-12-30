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
package net.rptools.maptool.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.eventbus.Subscribe;
import java.awt.EventQueue;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.rptools.maptool.client.events.PlayerStatusChanged;
import net.rptools.maptool.events.MapToolEventBus;
import net.rptools.maptool.model.GUID;
import net.rptools.maptool.model.player.Player;
import net.rptools.maptool.server.proto.Message;
import net.rptools.maptool.server.proto.PlayerDto;
import net.rptools.maptool.server.proto.UpdatePlayerStatusMsg;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.Mockito;

/** A player's status from the server is applied on the event dispatch thread. */
@Timeout(30)
class ClientMessageHandlerPlayerStatusTest {
  private Object subscriber;

  @AfterEach
  void cleanUp() {
    if (subscriber != null) {
      new MapToolEventBus().getMainEventBus().unregister(subscriber);
    }
  }

  private static Player player(String name) {
    return Player.fromDto(PlayerDto.newBuilder().setName(name).setRole("PLAYER").build());
  }

  private static byte[] status(String name, GUID zoneId) {
    return Message.newBuilder()
        .setUpdatePlayerStatusMsg(
            UpdatePlayerStatusMsg.newBuilder()
                .setPlayer(name)
                .setZoneGuid(zoneId.toString())
                .setLoaded(true))
        .build()
        .toByteArray();
  }

  /** Completes with whether the status change was announced on the event dispatch thread. */
  private CompletableFuture<Boolean> announcedOnTheEventThread(Player player) {
    var announced = new CompletableFuture<Boolean>();
    subscriber =
        new Object() {
          @Subscribe
          void statusChanged(PlayerStatusChanged e) {
            if (e.player() == player) {
              announced.complete(EventQueue.isDispatchThread());
            }
          }
        };
    new MapToolEventBus().getMainEventBus().register(subscriber);
    return announced;
  }

  @Test
  void aStatusFromTheNetworkIsAppliedOnTheEventDispatchThread() throws Exception {
    var player = player("status-probe");
    var client = Mockito.mock(MapToolClient.class);
    Mockito.when(client.getPlayerList()).thenReturn(List.of(player));
    var announced = announcedOnTheEventThread(player);
    var zoneId = new GUID();

    new ClientMessageHandler(client).handleMessage("server", status("status-probe", zoneId));

    assertTrue(announced.get(10, TimeUnit.SECONDS));
    assertEquals(zoneId, player.getZoneId());
  }

  @Test
  void aStatusIsAppliedAfterThePlayerItIsAboutHasBeenAdded() throws Exception {
    var player = player("late-probe");
    List<Player> players = new CopyOnWriteArrayList<>();
    var client = Mockito.mock(MapToolClient.class);
    Mockito.when(client.getPlayerList()).thenReturn(players);
    var announced = announcedOnTheEventThread(player);

    // The player's arrival has been received and is waiting on the event dispatch thread, which
    // is still busy with earlier work, when the player's status arrives.
    var busy = new CountDownLatch(1);
    EventQueue.invokeLater(
        () -> {
          try {
            busy.await();
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
        });
    EventQueue.invokeLater(() -> players.add(player));

    new ClientMessageHandler(client).handleMessage("server", status("late-probe", new GUID()));
    busy.countDown();

    assertTrue(announced.get(10, TimeUnit.SECONDS));
  }
}
