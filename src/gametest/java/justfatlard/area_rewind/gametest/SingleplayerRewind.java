package justfatlard.area_rewind.gametest;

import justfatlard.area_rewind.api.AreaRewindApi;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

/**
 * In a world of one's own: an area reset there is applied the next time that world is opened, and
 * never in another world opened in between, though both share the game's one config folder.
 */
public final class SingleplayerRewind implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		TestWorldSave save;
		BlockPos marker;
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			save = world.getWorldSave();
			TestServerContext server = world.getServer();
			TestServerConnection connection = world.getConnection();
			connection.waitForChunksRender();
			BlockPos spawn = server.computeOnServer(s -> connection.getServerPlayer().blockPosition());
			marker = new BlockPos(((spawn.getX() >> 4) + 4) * 16 + 8, 250, ((spawn.getZ() >> 4) + 4) * 16 + 8);
			BlockPos at = marker;
			server.runOnServer(s -> {
				s.overworld().getChunk(at);
				s.overworld().setBlockAndUpdate(at, Blocks.DIAMOND_BLOCK.defaultBlockState());
			});
			server.runCommand("area mark sandbox " + at.getX() + " 0 " + at.getZ() + " " + at.getX() + " 0 " + at.getZ());
			server.runCommand("area reset sandbox");
			int queued = server.computeOnServer(s -> AreaRewindApi.queued().size());
			if (queued != 1) throw new AssertionError("a reset queued in singleplayer left " + queued + " jobs waiting, not 1");
		}

		try (TestSingleplayerContext other = context.worldBuilder().create()) {
			int seen = other.getServer().computeOnServer(s -> AreaRewindApi.queued().size() + AreaRewindApi.areas().size());
			if (seen != 0) throw new AssertionError("another world saw " + seen + " areas and jobs from the first");
		}

		try (TestSingleplayerContext again = save.open()) {
			TestServerContext server = again.getServer();
			BlockPos at = marker;
			boolean gone = server.computeOnServer(s -> {
				s.overworld().getChunk(at);
				return !s.overworld().getBlockState(at).is(Blocks.DIAMOND_BLOCK);
			});
			if (!gone) throw new AssertionError("the reset was not applied when the world was opened again");
			int left = server.computeOnServer(s -> AreaRewindApi.queued().size());
			if (left != 0) throw new AssertionError(left + " jobs still wait after the world was opened again");
		}
		System.out.println("[area-rewind test] PASSED SingleplayerRewind");
	}
}
