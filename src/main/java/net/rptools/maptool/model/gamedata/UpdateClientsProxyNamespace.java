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
package net.rptools.maptool.model.gamedata;

import java.util.Set;
import net.rptools.lib.MD5Key;
import net.rptools.maptool.client.MapTool;
import net.rptools.maptool.language.I18N;
import net.rptools.maptool.model.AssetManager;
import net.rptools.maptool.model.gamedata.data.DataValue;
import net.rptools.maptool.model.gamedata.proto.GameDataDto;
import net.rptools.maptool.model.gamedata.proto.GameDataValueDto;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

class UpdateClientsProxyNamespace implements Namespace {
  private static final Logger log = LogManager.getLogger(UpdateClientsProxyNamespace.class);
  private final Namespace delegate;

  public UpdateClientsProxyNamespace(Namespace delegate) {
    this.delegate = delegate;
  }

  @Override
  public String getType() {
    return delegate.getType();
  }

  @Override
  public String getName() {
    return delegate.getName();
  }

  @Override
  public DataValue getProperty(String name) {
    return delegate.getProperty(name);
  }

  @Override
  public Set<DataValue> getProperties() {
    return delegate.getProperties();
  }

  /**
   * Notifies remote clients of a change to a property.
   *
   * @param data the data value of the property
   */
  private void notifyClientsOfDataUpdate(DataValue data) {
    try {
      var dto = data.toDto();
      sendAssetToServer(dto);
      MapTool.serverCommand().updateData(delegate.getType(), delegate.getName(), dto);
    } catch (Throwable t) {
      log.error(I18N.getText("data.error.sendingUpdate"), t);
    }
  }

  @Override
  public DataValue setProperty(DataValue value) {
    var newValue = delegate.setProperty(value);
    notifyClientsOfDataUpdate(newValue);
    return newValue;
  }

  @Override
  public boolean setPropertyIfNotSet(DataValue value) {
    var changed = delegate.setPropertyIfNotSet(value);
    if (changed) {
      notifyClientsOfDataUpdate(value);
    }
    return changed;
  }

  @Override
  public void removeProperty(String name) {
    delegate.removeProperty(name);
    MapTool.serverCommand().removeData(delegate.getType(), delegate.getName(), name);
  }

  @Override
  public GameDataDto toDto() {
    return delegate.toDto();
  }

  /**
   * Sends the asset an asset-valued property refers to, before the property itself. A server that
   * is not this client's own has no way to fetch an asset it was never sent, and resolving the
   * property waits for the asset.
   *
   * @param value the value about to be sent.
   */
  static void sendAssetToServer(GameDataValueDto value) {
    if (value.getValueCase() != GameDataValueDto.ValueCase.ASSET_VALUE) {
      return;
    }
    var asset = AssetManager.getAsset(new MD5Key(value.getAssetValue()));
    if (asset == null) {
      log.warn("Game data references an asset that is not available locally; not sending it.");
      return;
    }
    MapTool.serverCommand().putAsset(asset);
  }

  /**
   * Sends the assets that the asset-valued properties of a namespace refer to.
   *
   * @param dto the namespace about to be sent.
   * @see #sendAssetToServer(GameDataValueDto)
   */
  static void sendAssetsToServer(GameDataDto dto) {
    for (var value : dto.getValuesList()) {
      sendAssetToServer(value);
    }
  }
}
