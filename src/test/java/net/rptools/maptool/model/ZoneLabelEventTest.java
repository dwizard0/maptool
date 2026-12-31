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

import com.google.common.eventbus.Subscribe;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import net.rptools.maptool.client.MapTool;
import net.rptools.maptool.events.MapToolEventBus;
import net.rptools.maptool.model.zones.LabelAdded;
import net.rptools.maptool.model.zones.LabelChanged;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Putting a label on a map announces whether the label is new or changed. */
@Timeout(30)
class ZoneLabelEventTest {
  private Object subscriber;
  private Campaign clientCampaignBefore;

  @AfterEach
  void cleanUp() throws Exception {
    if (subscriber != null) {
      new MapToolEventBus().getMainEventBus().unregister(subscriber);
    }
    if (clientCampaignBefore != null) {
      ModelThread.invokeAndWait(
          () -> {
            MapTool.getClient().setCampaign(clientCampaignBefore);
            return null;
          });
    }
  }

  @Test
  void aNewLabelIsAnnouncedAsAddedAndAnExistingOneAsChanged() throws Exception {
    // The map is in the client's campaign, whose events reach the main bus.
    var zone = ZoneFactory.createZone();
    var campaign = new Campaign();
    campaign.putZone(zone);
    clientCampaignBefore = ModelThread.invokeAndWait(() -> MapTool.getClient().getCampaign());
    ModelThread.invokeAndWait(
        () -> {
          MapTool.getClient().setCampaign(campaign);
          return null;
        });

    List<Object> heard = new CopyOnWriteArrayList<>();
    subscriber =
        new Object() {
          @Subscribe
          void added(LabelAdded e) {
            heard.add(e);
          }

          @Subscribe
          void changed(LabelChanged e) {
            heard.add(e);
          }
        };
    new MapToolEventBus().getMainEventBus().register(subscriber);

    var label = new Label("probe", 10, 20);
    ModelThread.invokeAndWait(
        () -> {
          zone.putLabel(label);
          zone.putLabel(label);
          return null;
        });

    assertEquals(List.of(new LabelAdded(label), new LabelChanged(label)), heard);
  }
}
