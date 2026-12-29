package justfatlard.area_rewind.gametest;

import justfatlard.area_rewind.api.AreaRewindApi;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;

/** Marking a name again moves the area for whoever marked it and for an operator, and for nobody else, as removing it does. */
public class AreasKeepTheirMarker {
	private static final String NAME = "keeps_its_marker";

	@GameTest
	public void onlyItsMarkerMovesAnArea(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		CommandSourceStack marker = server.createCommandSourceStack().withPermission(LevelBasedPermissionSet.ALL);
		var player = helper.makeMockServerPlayerInLevel();
		CommandSourceStack stranger = player.createCommandSourceStack().withPermission(LevelBasedPermissionSet.ALL);
		CommandSourceStack operator = stranger.withPermission(LevelBasedPermissionSet.GAMEMASTER);

		mark(server, marker, 1000);
		check(helper, 1000, marker.getTextName(), "marked");
		mark(server, stranger, 2000);
		check(helper, 1000, marker.getTextName(), "after somebody else marked it");
		mark(server, marker, 3000);
		check(helper, 3000, marker.getTextName(), "after its own marker moved it");
		mark(server, operator, 4000);
		check(helper, 4000, stranger.getTextName(), "after an operator moved it");

		server.getCommands().performPrefixedCommand(operator, "area remove " + NAME);
		helper.succeed();
	}

	private static void mark(MinecraftServer server, CommandSourceStack source, int x) {
		server.getCommands().performPrefixedCommand(source, "area mark " + NAME + " " + x + " 0 0 " + x + " 0 0");
	}

	private static void check(GameTestHelper helper, int x, String by, String when) {
		var area = AreaRewindApi.areas().stream().filter(one -> one.name().equals(NAME)).findFirst().orElse(null);
		helper.assertTrue(area != null && area.minChunkX() == x >> 4 && area.markedBy().equals(by), Component.literal(when + ": " + area));
	}
}
