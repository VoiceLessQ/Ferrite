package me.apika.apikaprobe;

import net.fabricmc.api.ClientModInitializer;

public class FerriteClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		ClientLagMonitor.register();
		EntityRenderMonitor.register();
		AutoTestClient.register();
		OpenTestClient.register();
	}
}
