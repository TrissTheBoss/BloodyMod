package dev.bloodymod.client;

import java.nio.file.Path;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class BloodyModClient implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("BloodyMod");

    @Override
    public void onInitializeClient() {
        String dll = System.getenv("BLOODYMOD_ABI_PROBE_DLL");
        if (dll == null || dll.isBlank()) {
            return;
        }
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            try {
                var window = client.getWindow();
                NativeAbiProbe.run(Path.of(dll), window.getWidth(), window.getHeight());
                LOGGER.info("Blood ABI probe passed");
            } catch (Exception | LinkageError failure) {
                LOGGER.error("Blood ABI probe failed", failure);
            }
        });
    }
}
