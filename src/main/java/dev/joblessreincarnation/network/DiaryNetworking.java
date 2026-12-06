package dev.joblessreincarnation.network;

import dev.joblessreincarnation.client.diary.DiaryClientData;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

public final class DiaryNetworking {
    public static void register(PayloadRegistrar registrar) {
        registrar.playToClient(DiarySnapshotPayload.TYPE, DiarySnapshotPayload.STREAM_CODEC,
                (payload, context) -> DiaryClientData.receive(context.connection(), payload));
    }

    private DiaryNetworking() {}
}
