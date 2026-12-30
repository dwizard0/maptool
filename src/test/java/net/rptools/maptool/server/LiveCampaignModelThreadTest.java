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

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import net.rptools.maptool.client.MapTool;
import net.rptools.maptool.model.Campaign;
import net.rptools.maptool.model.ModelThread;
import net.rptools.maptool.model.ModelThreadTestAccess;
import net.rptools.maptool.model.player.PlayerDatabaseFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The live campaigns, the client's and the server's, are set and reached only on the model thread.
 */
@Timeout(30)
public class LiveCampaignModelThreadTest {
  private String strictBefore;
  private Campaign clientCampaignBefore;

  @BeforeEach
  void strict() throws Exception {
    strictBefore = System.getProperty(ModelThread.STRICT_PROPERTY);
    System.setProperty(ModelThread.STRICT_PROPERTY, "true");
    ModelThread.useDedicatedThread();
    clientCampaignBefore = ModelThread.invokeAndWait(() -> MapTool.getClient().getCampaign());
  }

  @AfterEach
  void restore() throws Exception {
    ModelThread.invokeAndWait(
        () -> {
          MapTool.getClient().setCampaign(clientCampaignBefore);
          return null;
        });
    ModelThreadTestAccess.useEventDispatchThread();
    if (strictBefore == null) {
      System.clearProperty(ModelThread.STRICT_PROPERTY);
    } else {
      System.setProperty(ModelThread.STRICT_PROPERTY, strictBefore);
    }
  }

  private static MapToolServer server(Campaign campaign) {
    return new MapToolServer(
        "test",
        campaign,
        null,
        false,
        new ServerPolicy(),
        PlayerDatabaseFactory.getDefaultPlayerDatabase("player", "gm"));
  }

  @Test
  void theServersCampaignIsReachedOnTheModelThread() throws Exception {
    var server = server(new Campaign());

    assertNotNull(ModelThread.invokeAndWait(server::getCampaign));
    assertThrows(IllegalStateException.class, server::getCampaign);
  }

  @Test
  void theServersCampaignIsReplacedOnTheModelThread() throws Exception {
    var server = server(new Campaign());
    var replacement = new Campaign();

    assertThrows(IllegalStateException.class, () -> server.setCampaign(new Campaign()));
    ModelThread.invokeAndWait(
        () -> {
          server.setCampaign(replacement);
          return null;
        });

    assertSame(replacement, ModelThread.invokeAndWait(server::getCampaign));
  }

  @Test
  void theClientsCampaignIsReplacedOnTheModelThread() throws Exception {
    var client = MapTool.getClient();
    var replacement = new Campaign();

    assertThrows(IllegalStateException.class, () -> client.setCampaign(new Campaign()));
    ModelThread.invokeAndWait(
        () -> {
          client.setCampaign(replacement);
          return null;
        });

    assertSame(replacement, ModelThread.invokeAndWait(client::getCampaign));
  }
}
