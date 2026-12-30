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
package net.rptools.maptool.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.awt.Color;
import java.util.List;
import net.rptools.maptool.client.ui.token.XTokenOverlay;
import net.rptools.maptool.model.library.addon.AddOnTestLibrary;
import net.rptools.maptool.server.proto.TokenUpdateDto;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/**
 * A token on the server takes what it needs from its own campaign, not from the client's: a server
 * may have no client campaign, or one that differs from its own.
 */
class TokenOwnCampaignTest {

  private static Campaign campaignWithStates(String... states) {
    var campaign = new Campaign();
    var map = campaign.getTokenStatesMap();
    map.clear();
    for (var state : states) {
      map.put(state, new XTokenOverlay(state, Color.RED, 2));
    }
    return campaign;
  }

  @Test
  void aCopiedOrReceivedTokenKeepsItsPropertyTypeWithoutAClientCampaign() {
    var original = new Token("probe", null);
    original.setPropertyType("Starship");
    var dto = original.toDto();

    // The mock client has no campaign, so anything that reads the client's campaign fails.
    try (var mocks = AddOnTestLibrary.mockMapTool(false)) {
      assertNull(mocks.client().getCampaign());

      assertEquals("Starship", Token.fromDto(dto).getPropertyType());
      assertEquals("Starship", new Token(original).getPropertyType());
    }
  }

  @Test
  void setAllStatesUsesTheStatesOfTheTokensOwnCampaign() {
    var own = campaignWithStates("OwnA", "OwnB");
    var zone = ZoneFactory.createZone();
    own.putZone(zone);
    var token = new Token("probe", null);
    zone.putToken(token);

    try (var mocks = AddOnTestLibrary.mockMapTool(false)) {
      Mockito.when(mocks.client().getCampaign()).thenReturn(campaignWithStates("ClientOnly"));

      token.updateProperties(List.of(TokenUpdateDto.newBuilder().setSetAllStates(true).build()));
    }

    assertEquals(Boolean.TRUE, token.getState("OwnA"));
    assertEquals(Boolean.TRUE, token.getState("OwnB"));
    assertNull(token.getState("ClientOnly"));
  }
}
