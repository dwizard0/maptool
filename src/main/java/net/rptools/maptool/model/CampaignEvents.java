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

import com.google.common.eventbus.EventBus;
import javax.annotation.Nonnull;

/**
 * Where a campaign's model sends its events.
 *
 * <p>Each campaign has one. Its events go to the bus the campaign is attached to: the campaign's
 * own bus by default, or another bus once something attaches it there. A client attaches its
 * campaign to the main bus, so the client's UI hears its own campaign exactly as before, on the
 * same bus and in the same order. A server's copy of a campaign is not attached, so its events stay
 * on its own bus and never reach a client's UI.
 */
public final class CampaignEvents {
  private final EventBus ownBus = new EventBus("campaign");
  private volatile @Nonnull EventBus target = ownBus;

  /**
   * Returns the campaign's own bus, which receives the campaign's events while it isn't attached
   * elsewhere.
   *
   * @return the campaign's own bus.
   */
  public EventBus getOwnBus() {
    return ownBus;
  }

  /**
   * Sends the campaign's events to the given bus from now on.
   *
   * @param bus the bus, usually the client's main bus.
   */
  public void attachTo(@Nonnull EventBus bus) {
    target = bus;
  }

  /** Sends the campaign's events to its own bus again. */
  public void detach() {
    target = ownBus;
  }

  /**
   * Returns whether the campaign's events currently go to the given bus.
   *
   * @param bus the bus.
   * @return {@code true} if the campaign is attached to that bus.
   */
  public boolean isAttachedTo(EventBus bus) {
    return target == bus;
  }

  /**
   * Sends an event from the campaign's model.
   *
   * @param event the event.
   */
  public void post(@Nonnull Object event) {
    target.post(event);
  }
}
