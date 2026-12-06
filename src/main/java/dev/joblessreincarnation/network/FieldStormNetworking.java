package dev.joblessreincarnation.network;

import dev.joblessreincarnation.client.storm.FieldStormClientData;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public final class FieldStormNetworking {
    public static void register(PayloadRegistrar registrar) {
        registrar.playToClient(FieldStormPayload.TYPE, FieldStormPayload.STREAM_CODEC,
                (payload, context) -> FieldStormClientData.receive(context.connection(), payload));
        registrar.playToClient(FieldStormStrikePayload.TYPE, FieldStormStrikePayload.STREAM_CODEC,
                (payload, context) -> FieldStormClientData.receive(context.connection(), payload));
    }

    private FieldStormNetworking() {}
}
