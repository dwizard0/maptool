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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.common.eventbus.EventBus;
import com.google.common.eventbus.Subscribe;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.rptools.maptool.model.zones.GridChanged;
import net.rptools.maptool.model.zones.TokensAdded;
import net.rptools.maptool.model.zones.TokensRemoved;
import org.junit.jupiter.api.Test;

/** A campaign's model sends its events through the campaign, to the bus it is attached to. */
public class CampaignEventsTest {

  /** Records every event a bus delivers. */
  public static class Recorder {
    final List<Object> events = Collections.synchronizedList(new ArrayList<>());

    @Subscribe
    public void any(Object event) {
      events.add(event);
    }

    List<TokensAdded> tokensAdded(Zone zone) {
      synchronized (events) {
        return events.stream()
            .filter(TokensAdded.class::isInstance)
            .map(TokensAdded.class::cast)
            .filter(e -> e.zone() == zone)
            .toList();
      }
    }
  }

  private static Recorder listen(EventBus bus) {
    var recorder = new Recorder();
    bus.register(recorder);
    return recorder;
  }

  /**
   * Returns a new map, once its own start-up notices (its grid is announced later, on the model
   * thread) have gone, so they don't land in a test's campaign.
   */
  private static Zone zone() throws Exception {
    var zone = ZoneFactory.createZone();
    ModelThread.invokeAndWait(() -> null);
    return zone;
  }

  private static Token token() {
    return new Token("probe", null);
  }

  @Test
  void aCampaignThatIsNotAttachedKeepsItsEventsOnItsOwnBus() throws Exception {
    var campaign = new Campaign();
    var zone = zone();
    campaign.putZone(zone);
    var own = listen(campaign.getEvents().getOwnBus());
    var elsewhere = new EventBus("elsewhere");
    var other = listen(elsewhere);

    zone.putToken(token());

    assertEquals(1, own.tokensAdded(zone).size());
    assertTrue(other.events.isEmpty());
  }

  @Test
  void anAttachedCampaignSendsItsEventsToThatBusUntilDetached() throws Exception {
    var campaign = new Campaign();
    var zone = zone();
    campaign.putZone(zone);
    var bus = new EventBus("main");
    var main = listen(bus);
    var own = listen(campaign.getEvents().getOwnBus());

    campaign.getEvents().attachTo(bus);
    zone.putToken(token());
    campaign.getEvents().detach();
    zone.putToken(token());

    assertEquals(1, main.tokensAdded(zone).size());
    assertEquals(1, own.tokensAdded(zone).size());
  }

  @Test
  void eventsKeepTheOrderTheyWereRaisedIn() throws Exception {
    var campaign = new Campaign();
    var zone = zone();
    campaign.putZone(zone);
    var own = listen(campaign.getEvents().getOwnBus());

    var token = token();
    zone.putToken(token);
    zone.removeToken(token.getId());
    zone.getGrid().setSize(zone.getGrid().getSize() + 10);

    var types = own.events.stream().map(Object::getClass).toList();
    assertEquals(List.of(TokensAdded.class, TokensRemoved.class, GridChanged.class), types);
  }

  @Test
  void aServersCopyOfACampaignDoesNotReachTheBusTheOriginalIsAttachedTo() throws Exception {
    var original = new Campaign();
    original.putZone(zone());
    var bus = new EventBus("main");
    original.getEvents().attachTo(bus);
    var main = listen(bus);

    var copy = new Campaign(original);
    var copyOwn = listen(copy.getEvents().getOwnBus());
    var copiedZone = copy.getZones().getFirst();
    copiedZone.putToken(token());

    assertSame(copy, copiedZone.getCampaign());
    assertEquals(1, copyOwn.tokensAdded(copiedZone).size());
    assertTrue(main.events.isEmpty());
  }

  @Test
  void aZoneMovesWithItsCampaign() throws Exception {
    var first = new Campaign();
    var second = new Campaign();
    var zone = zone();
    var firstOwn = listen(first.getEvents().getOwnBus());
    var secondOwn = listen(second.getEvents().getOwnBus());

    first.putZone(zone);
    first.removeZone(zone.getId());
    assertNull(zone.getCampaign());
    zone.putToken(token());
    second.putZone(zone);
    zone.putToken(token());

    assertTrue(firstOwn.events.isEmpty());
    assertEquals(1, secondOwn.tokensAdded(zone).size());
  }

  @Test
  void aZoneInNoCampaignHasNobodyToTell() throws Exception {
    var campaign = new Campaign();
    var own = listen(campaign.getEvents().getOwnBus());
    var zone = zone();

    zone.putToken(token());
    campaign.putZone(zone);

    assertTrue(own.events.isEmpty());
  }

  @Test
  void removingAllZonesUnlinksThem() throws Exception {
    var campaign = new Campaign();
    var zone = zone();
    campaign.putZone(zone);

    campaign.removeAllZones();

    assertNull(zone.getCampaign());
  }

  @Test
  void aCampaignBuiltFromItsTransferFormLinksItsZones() throws Exception {
    var original = new Campaign();
    original.putZone(zone());

    var received = Campaign.fromDto(original.toDto());
    var receivedOwn = listen(received.getEvents().getOwnBus());
    var zone = received.getZones().getFirst();
    zone.putToken(token());

    assertSame(received, zone.getCampaign());
    assertEquals(1, receivedOwn.tokensAdded(zone).size());
  }

  /** Throws on every event it gets. */
  public static class Thrower {
    @Subscribe
    public void any(Object event) {
      throw new IllegalStateException("subscriber failure");
    }
  }

  @Test
  void aSubscriberThatThrowsStopsNeitherTheEventNorTheNextOne() throws Exception {
    var campaign = new Campaign();
    var zone = zone();
    campaign.putZone(zone);
    var bus = new EventBus("main");
    // Registered first, so it gets each event before the recorder does.
    bus.register(new Thrower());
    var main = listen(bus);
    campaign.getEvents().attachTo(bus);

    zone.putToken(token());
    zone.putToken(token());

    assertEquals(2, main.tokensAdded(zone).size());
  }
}
