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
package net.rptools.maptool.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.rptools.lib.io.PackedFile;
import net.rptools.maptool.model.Asset;
import net.rptools.maptool.model.AssetManager;
import net.rptools.maptool.model.gamedata.DataStoreManager;
import net.rptools.maptool.model.gamedata.proto.DataStoreDto;
import net.rptools.maptool.model.gamedata.proto.GameDataDto;
import net.rptools.maptool.model.gamedata.proto.GameDataValueDto;
import net.rptools.maptool.model.library.LibraryManager;
import net.rptools.maptool.model.library.addon.AddOnTestLibrary;
import net.rptools.maptool.model.library.proto.AddOnLibraryDto;
import net.rptools.maptool.model.library.proto.AddOnLibraryListDto;
import net.rptools.maptool.model.library.proto.AddOnLibraryListDto.AddOnLibraryEntryDto;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Reading a campaign file's game data and add-ons for a server, which keeps its own copies of them,
 * compared with a client's import of the same file.
 */
class ServerCampaignLoadTest {
  private static final String TYPE = "addon";

  @TempDir Path tempDir;

  private String namespace;
  private Asset addOnAsset;
  private Asset noteAsset;
  private DataStoreDto gameData;
  private AddOnLibraryListDto addOns;
  private PackedFile file;

  private static byte[] addOn(String namespace) throws IOException {
    var bytes = new ByteArrayOutputStream();
    try (var zip = new ZipOutputStream(bytes)) {
      zip.putNextEntry(new ZipEntry("library.json"));
      zip.write(
          "{\"name\": \"Test\", \"version\": \"1.0\", \"namespace\": \"%s\"}"
              .formatted(namespace)
              .getBytes(StandardCharsets.UTF_8));
    }
    return bytes.toByteArray();
  }

  private static void invoke(String method, Class<?> argType, PackedFile file, Object arg)
      throws Exception {
    var m = PersistenceUtil.class.getDeclaredMethod(method, PackedFile.class, argType);
    m.setAccessible(true);
    m.invoke(null, file, arg);
  }

  private static void invoke(String method, PackedFile file) throws Exception {
    var m = PersistenceUtil.class.getDeclaredMethod(method, PackedFile.class);
    m.setAccessible(true);
    m.invoke(null, file);
  }

  /** Writes game data, with an asset-valued property, and an add-on, as a save does. */
  @BeforeEach
  void writeACampaignFile() throws Exception {
    namespace = AddOnTestLibrary.uniqueNamespace("serverload");
    addOnAsset = Asset.Type.MTLIB.getFactory().apply(namespace, addOn(namespace));
    noteAsset = Asset.createTextAsset("note", "a note".getBytes(StandardCharsets.UTF_8));
    gameData =
        DataStoreDto.newBuilder()
            .addData(
                GameDataDto.newBuilder()
                    .setType(TYPE)
                    .setNamespace(namespace)
                    .addValues(
                        GameDataValueDto.newBuilder().setName("greeting").setStringValue("hello"))
                    .addValues(
                        GameDataValueDto.newBuilder()
                            .setName("note")
                            .setAssetValue(noteAsset.getMD5Key().toString())))
            .build();
    addOns =
        AddOnLibraryListDto.newBuilder()
            .addLibraries(
                AddOnLibraryEntryDto.newBuilder()
                    .setDetails(
                        AddOnLibraryDto.newBuilder().setNamespace(namespace).setVersion("1.0"))
                    .setMd5Hash(addOnAsset.getMD5Key().toString()))
            .build();

    AssetManager.setUsePersistentCache(false);
    AssetManager.putAsset(addOnAsset);
    AssetManager.putAsset(noteAsset);
    file = new PackedFile(tempDir.resolve("server.cmpgn").toFile());
    invoke("saveGameData", DataStoreDto.class, file, gameData);
    invoke("saveAddOnLibraries", AddOnLibraryListDto.class, file, addOns);
  }

  @AfterEach
  void cleanUp() throws IOException {
    file.close();
    new LibraryManager().deregisterAddOnLibraryLocally(namespace);
    new DataStoreManager().getDefaultDataStore().clear();
    AssetManager.removeAsset(addOnAsset.getMD5Key());
    AssetManager.removeAsset(noteAsset.getMD5Key());
    AssetManager.setUsePersistentCache(true);
  }

  @Test
  void aServerGetsTheFilesGameDataAndAddOnsAndThisProcessKeepsNeither() throws Exception {
    // As on a server just started: neither asset is held yet.
    AssetManager.removeAsset(addOnAsset.getMD5Key());
    AssetManager.removeAsset(noteAsset.getMD5Key());

    var loaded = PersistenceUtil.readServerCopies(null, file);

    assertEquals(gameData, loaded.gameData());
    assertEquals(addOns, loaded.addOns());
    assertFalse(new LibraryManager().addOnLibraryExists(namespace));
    assertTrue(
        new DataStoreManager().getDefaultDataStore().getNamespace(TYPE, namespace).isEmpty());
    // Players fetch both from the server.
    assertTrue(AssetManager.hasAsset(addOnAsset.getMD5Key()));
    assertTrue(AssetManager.hasAsset(noteAsset.getMD5Key()));
  }

  @Test
  void aClientStillImportsTheGameDataAndRegistersTheAddOns() throws Exception {
    try (var mocks = AddOnTestLibrary.mockMapTool(true)) {
      invoke("loadGameData", file);
      invoke("loadAddOnLibraries", file);
    }

    assertTrue(new LibraryManager().addOnLibraryExists(namespace));
    var stored = new DataStoreManager().getDefaultDataStore().getNamespace(TYPE, namespace);
    assertTrue(stored.isPresent());
    assertEquals("hello", stored.get().getProperty("greeting").asString());
  }
}
