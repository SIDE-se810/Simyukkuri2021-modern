package org.simyukkuri.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Golden test for save-data compatibility.
 *
 * <p>The fixture was produced by the pre-modernization code (Jackson 2.9.9):
 * {@code golden-save-2.9.9.dat} is a real save file and
 * {@code golden-save-2.9.9.json} is the JSON decrypted from it.
 * Per the Phase 0 plan, the comparison is "decrypted original JSON" vs
 * "loaded -&gt; re-saved -&gt; decrypted JSON", compared semantically as JSON
 * trees. Comparing two round-tripped saves with each other is not allowed:
 * the loader silently drops unknown properties, so a dropped field would be
 * missing from both and the loss would go unnoticed. Byte comparison is also
 * impossible because the encryption salt/nonce are random per save.
 */
public class SaveDataGoldenTest {

	private static final String FIXTURE_DAT = "/golden/golden-save-2.9.9.dat";
	private static final String FIXTURE_JSON = "/golden/golden-save-2.9.9.json";

	@TempDir
	File tempDir;

	/** Decrypts a save file to its JSON text, using the codec's own decoder. */
	private static String decryptToJson(File saveFile) throws Exception {
		byte[] payload = Files.readAllBytes(saveFile.toPath());
		Method m = SaveDataCodec.class.getDeclaredMethod("decryptSaveBytes", byte[].class);
		m.setAccessible(true);
		byte[] gz = (byte[]) m.invoke(null, payload);
		return SaveDataCodec.decompressGzipToString(gz);
	}

	private File copyFixtureToTemp() throws Exception {
		File dat = new File(tempDir, "golden-save-2.9.9.dat");
		try (InputStream is = getClass().getResourceAsStream(FIXTURE_DAT)) {
			assertNotNull(is, "fixture save must be on the test classpath");
			Files.copy(is, dat.toPath());
		}
		return dat;
	}

	private String readGoldenJson() throws Exception {
		File json = new File(tempDir, "golden-save-2.9.9.json");
		try (InputStream is = getClass().getResourceAsStream(FIXTURE_JSON)) {
			assertNotNull(is, "fixture JSON must be on the test classpath");
			Files.copy(is, json.toPath());
		}
		return new String(Files.readAllBytes(json.toPath()), StandardCharsets.UTF_8);
	}

	@Test
	@DisplayName("ゴールデン: 2.9.9時代のセーブが復号でき、元のJSONと意味的に一致する")
	public void testFixtureDecryptsToGoldenJson() throws Exception {
		File dat = copyFixtureToTemp();
		ObjectMapper mapper = new ObjectMapper();
		JsonNode expected = mapper.readTree(readGoldenJson());
		JsonNode actual = mapper.readTree(decryptToJson(dat));
		assertEquals(expected, actual);
	}

	@Test
	@DisplayName("ゴールデン: 旧セーブをロード→再保存しても元のJSONから欠落しない")
	public void testLoadAndResavePreservesOriginalJson() throws Exception {
		File dat = copyFixtureToTemp();
		World world = SaveDataCodec.load(dat);

		File resaved = new File(tempDir, "resaved.dat");
		SaveDataCodec.save(world, resaved);

		ObjectMapper mapper = new ObjectMapper();
		JsonNode expected = mapper.readTree(readGoldenJson());
		JsonNode actual = mapper.readTree(decryptToJson(resaved));
		assertEquals(expected, actual,
				"fields present in the original save must survive a load/save round trip");
	}
}
