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
import static org.junit.jupiter.api.Assertions.assertSame;

import net.rptools.maptool.model.Campaign;
import net.rptools.maptool.model.ModelThread;
import net.rptools.maptool.model.Token;
import net.rptools.maptool.model.Zone;
import net.rptools.maptool.model.ZoneFactory;
import net.rptools.maptool.model.player.PlayerDatabaseFactory;
import net.rptools.maptool.server.proto.InitiativeListDto;
import net.rptools.maptool.server.proto.Message;
import net.rptools.maptool.server.proto.TokenInitiativeDto;
import net.rptools.maptool.server.proto.UpdateInitiativeMsg;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** The server's initiative list belongs to the server's own map. */
@Timeout(30)
public class ServerMessageHandlerInitiativeTest {

  @Test
  void anInitiativeUpdateIsAppliedToTheServersMap() throws Exception {
    Zone zone = ZoneFactory.createZone();
    Token token = new Token("probe", null);
    zone.putToken(token);
    var campaign = new Campaign();
    campaign.putZone(zone);
    var server =
        new MapToolServer(
            "test",
            campaign,
            null,
            false,
            new ServerPolicy(),
            PlayerDatabaseFactory.getDefaultPlayerDatabase("player", "gm"));
    var handler = new ServerMessageHandler(server);
    Zone serverZone = ModelThread.invokeAndWait(() -> server.getCampaign().getZone(zone.getId()));

    var list =
        InitiativeListDto.newBuilder()
            .setZoneId(zone.getId().toString())
            .setCurrent(0)
            .setRound(2)
            .addTokens(TokenInitiativeDto.newBuilder().setTokenId(token.getId().toString()));
    var msg =
        Message.newBuilder()
            .setUpdateInitiativeMsg(UpdateInitiativeMsg.newBuilder().setList(list))
            .build();
    handler.handleMessage("another-client", msg.toByteArray());
    ModelThread.invokeAndWait(() -> null);

    var applied = ModelThread.invokeAndWait(serverZone::getInitiativeList);
    assertEquals(2, applied.getRound());
    assertEquals(1, applied.getSize());
    assertSame(serverZone, applied.getZone());
  }

  @Test
  void aMapReceivedOverTheNetworkOwnsItsInitiativeList() {
    Zone zone = ZoneFactory.createZone();

    Zone received = Zone.fromDto(zone.toDto());

    assertSame(received, received.getInitiativeList().getZone());
  }
}
