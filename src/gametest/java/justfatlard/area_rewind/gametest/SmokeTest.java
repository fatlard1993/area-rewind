package justfatlard.area_rewind.gametest;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;

/**
 * This mod loads on a server, its entrypoint runs, and its command is there to type.
 *
 * <p>A server test, as the mod is server-only and never loads in a client.
 */
public class SmokeTest {

	@GameTest
	public void loadsAndRegistersItsCommand(GameTestHelper helper) {
		helper.assertTrue(FabricLoader.getInstance().isModLoaded("area-rewind-justfatlard"),
			Component.literal("area-rewind-justfatlard is not loaded: the test is testing nothing"));
		helper.assertTrue(helper.getLevel().getServer().getCommands().getDispatcher().getRoot().getChild("area") != null,
			Component.literal("the /area command was not registered"));
		helper.succeed();
	}
}
