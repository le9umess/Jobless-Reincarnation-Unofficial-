package dev.joblessreincarnation.client;

import dev.joblessreincarnation.JoblessReincarnation;
import dev.joblessreincarnation.client.dialogue.NpcDialogueClient;
import dev.joblessreincarnation.client.graduation.GraduationChantHud;
import dev.joblessreincarnation.client.npc.FamilyRendering;
import dev.joblessreincarnation.client.npc.SylphietteRendering;
import dev.joblessreincarnation.client.npc.NpcHeldModels;
import dev.joblessreincarnation.client.npc.RoxyRendering;
import dev.joblessreincarnation.npc.FamilyResidentEntity;
import dev.joblessreincarnation.registry.ModContent;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = JoblessReincarnation.MOD_ID, dist = Dist.CLIENT)
public final class JoblessReincarnationClient {
    public JoblessReincarnationClient(IEventBus modEventBus, net.neoforged.fml.ModContainer container) {
        container.registerConfig(net.neoforged.fml.config.ModConfig.Type.CLIENT, HudConfig.SPEC);
        dev.joblessreincarnation.client.turn.TurningPointInput.install();
        // Mods > this mod > Config: the client settings only, so the server's magic settings are not offered here.
        container.registerExtensionPoint(net.neoforged.neoforge.client.gui.IConfigScreenFactory.class, (mod, parent) -> ClientSettingsScreen.open(mod, parent));
        // Combat view: one point-of-view owner per tick, the staff turned to the crosshair once Epic Fight places its camera.
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.combat.CombatView::afterClientTick);
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.combat.CombatView::onLoggingOut);
        yesman.epicfight.api.client.event.EpicFightClientEventHooks.Camera.BUILD_TRANSFORM_POST.registerEvent(dev.joblessreincarnation.client.combat.StaffAim::afterCameraBuilt);
        modEventBus.addListener(dev.joblessreincarnation.client.hud.BrassHudPack::register);
        modEventBus.addListener(dev.joblessreincarnation.client.hud.BrassHudPack::reloadListener);
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.hud.BrassHudPack::finishFirstSelection);
        dev.joblessreincarnation.client.epic.EpicV01Client.install();
        dev.joblessreincarnation.client.omen.OmenGestureEpicModel.install();
        dev.joblessreincarnation.client.epic.EpicNpcRemodelClient.install();
        dev.joblessreincarnation.client.aura.AuraLayer.install();
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.aura.AuraBlade::onRenderHand);
        dev.joblessreincarnation.client.music.RegionMusicClient.register(modEventBus);
        PunchyFirstPerson.install();
        modEventBus.addListener(this::registerRenderers);
        modEventBus.addListener(dev.joblessreincarnation.client.aura.AuraOverlay::register);
        modEventBus.addListener(dev.joblessreincarnation.client.aura.AshOverlay::register);
        modEventBus.addListener(dev.joblessreincarnation.client.aura.FormHud::register);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.aura.FormHud::hideInnateIcon);
        modEventBus.addListener(dev.joblessreincarnation.client.aura.SwordChargeHud::register);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.aura.SwordChargeHud::hideEpicFightBar);
        modEventBus.addListener(NpcHeldModels::register);
        modEventBus.addListener(ReadingTomeModels::register);
        modEventBus.addListener(ReadingTomeModels::bake);
        modEventBus.addListener(WandHeldModel::register);
        modEventBus.addListener(WandHeldModel::bake);
        modEventBus.addListener(this::registerParticles);
        dev.joblessreincarnation.client.turn.TurningPointHud.register(modEventBus);
        modEventBus.addListener(this::registerHud);
        modEventBus.addListener(this::registerScreens);
        modEventBus.addListener(this::registerItemExtensions);
        modEventBus.addListener(SpellKeys::register);
        // A resource pack may add or drop the NPC eye skins: look for them again after every reload.
        modEventBus.addListener((net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent event) -> event.registerReloadListener(
                (net.minecraft.server.packs.resources.ResourceManagerReloadListener) manager -> {
                    dev.joblessreincarnation.client.epic.NpcEyes.forget();
                    dev.joblessreincarnation.client.graduation.GraduationSceneClient.reloaded();
                }));
        yesman.epicfight.api.client.event.EpicFightClientEventHooks.Camera.LOCK_ON_START.registerEvent(SpellKeys::keepCycleFromLockingOn);
        NeoForge.EVENT_BUS.addListener(ManaReadingPanel::onSystemMessage);
        NeoForge.EVENT_BUS.addListener(ManaReadingPanel::hideItemName);
        NeoForge.EVENT_BUS.addListener(StaffInput::beforeClientTick);
        NeoForge.EVENT_BUS.addListener(StaffInput::onInteraction);
        NeoForge.EVENT_BUS.addListener(StaffInput::afterClientTick);
        NeoForge.EVENT_BUS.addListener(SpellRecall::onScroll);
        NeoForge.EVENT_BUS.addListener(SpellRecallBar::hideVanilla);
        NeoForge.EVENT_BUS.addListener(JournalInput::onKeyInput);
        NeoForge.EVENT_BUS.addListener(JournalInput::onMouseInput);
        NeoForge.EVENT_BUS.addListener(DismissInputState::onKeyInput);
        NeoForge.EVENT_BUS.addListener(DismissInputState::onMouseInput);
        NeoForge.EVENT_BUS.addListener(EarthWallPreview::render);
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.boss.ArenaRing::render);
        // Boss bars: ours sit under any vanilla ones, and are dropped when leaving a world.
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.boss.BossBarHud::beforeGui);
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.boss.BossBarHud::afterVanillaBar);
        dev.joblessreincarnation.encounter.PaulDuel.installClientRoundCheck(
                dev.joblessreincarnation.client.boss.ClientBossBars::activePaulRound);
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.boss.ClientBossBars::onLoggingOut);
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.boss.ClientBossBars::onClone);
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.boss.BossBarDemo::register);
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.boss.BossBarDemo::poll);
        // Choosing what the NPCs call you: the screen is shown by the server side; these two are for development previews only.
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.naming.NamingDemo::register);
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.naming.NamingDemo::poll);
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.naming.NamingClient::tick);
        NeoForge.EVENT_BUS.addListener(NpcDialogueClient::tick);
        NeoForge.EVENT_BUS.addListener(NpcDialogueClient::logout);
        NeoForge.EVENT_BUS.addListener(NpcDialogueClient::clonePlayer);
        NeoForge.EVENT_BUS.addListener(NpcDialogueClient::unload);
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.graduation.GraduationInviteScreen::poll);
        RecallSelectionRequests.installExamPrediction();
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.graduation.GraduationSceneClient::tick);
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.graduation.GraduationSceneClient::logout);
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.graduation.GraduationSceneClient::clonePlayer);
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.graduation.GraduationSceneClient::unload);
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.graduation.GraduationSceneClient::actorLeft);
        NeoForge.EVENT_BUS.addListener(dev.joblessreincarnation.client.graduation.GraduationStormRenderer::render);
    }

    private void registerParticles(RegisterParticleProvidersEvent event) {
        event.registerSpecial(ModContent.FIRE_FOCUS.get(), new FireFocusParticle.Provider());
        event.registerSpriteSet(ModContent.SPELL_SPRITE.get(), SpellSpriteParticle.Provider::new);
        event.registerSpecial(ModContent.SPELL_BURST.get(), new SpellBurst());
    }

    private void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(dev.joblessreincarnation.worldgen.demon.keepsake.Keepsakes.type(), KeepsakeRenderer::new);
        event.registerBlockEntityRenderer(dev.joblessreincarnation.worldgen.demon.block.CampHearthEntity.type(), CampHearthRenderer::new);
        event.registerEntityRenderer(ModContent.WATER_BOLT.get(), WaterBoltRenderer::new);
        event.registerEntityRenderer(ModContent.RASTA_BEAR.get(), dev.joblessreincarnation.client.monster.RastaBearRenderer::new);
        event.registerEntityRenderer(ModContent.ACID_WOLF.get(), dev.joblessreincarnation.client.monster.AcidWolfRenderer::new);
        event.registerEntityRenderer(ModContent.GREAT_TORTOISE.get(), dev.joblessreincarnation.client.monster.GreatTortoiseRenderer::new);
        event.registerEntityRenderer(ModContent.STONE_TREANT.get(), dev.joblessreincarnation.client.monster.StoneTreantRenderer::new);
        event.registerEntityRenderer(ModContent.PAX_COYOTE.get(), dev.joblessreincarnation.client.monster.PaxCoyoteRenderer::new);
        event.registerEntityRenderer(ModContent.SPIRAL_CARABID.get(), dev.joblessreincarnation.client.monster.SpiralCarabidRenderer::new);
        event.registerEntityRenderer(ModContent.FIRE_BALL.get(), FireBallRenderer::new);
        event.registerEntityRenderer(ModContent.WATER_SHIELD.get(), WaterShieldRenderer::new);
        event.registerEntityRenderer(ModContent.MIRE.get(), MireRenderer::new);
        event.registerEntityRenderer(ModContent.ICICLE_FIELD.get(), IcicleFieldRenderer::new);
        event.registerEntityRenderer(ModContent.STONE_CANNON.get(), StoneCannonRenderer::new);
        // Formal OFF3-02 geometry, animation and texture ship in main resources for ordinary clients.
        event.registerEntityRenderer(ModContent.PRACTICE_DUMMY.get(), PracticeDummyRenderer::new);
        event.registerEntityRenderer(ModContent.ROXY_TUTOR.get(), RoxyRendering::create);
        event.registerEntityRenderer(ModContent.CARAVAGGIO.get(), dev.joblessreincarnation.client.graduation.CaravaggioRenderer::new);
        event.registerEntityRenderer(ModContent.PAUL_GREYRAT.get(), FamilyRendering.provider(FamilyResidentEntity.Member.PAUL));
        event.registerEntityRenderer(ModContent.ZENITH_GREYRAT.get(), FamilyRendering.provider(FamilyResidentEntity.Member.ZENITH));
        event.registerEntityRenderer(ModContent.LILIA_GREYRAT.get(), FamilyRendering.provider(FamilyResidentEntity.Member.LILIA));
        event.registerEntityRenderer(ModContent.SYLPHIETTE.get(), SylphietteRendering::create);
        event.registerEntityRenderer(ModContent.ROA_COACH.get(), dev.joblessreincarnation.client.roa.coach.RoaCoachRenderer::new);
        event.registerEntityRenderer(ModContent.ROA_ERIS.get(), dev.joblessreincarnation.client.epic.RoaBaseRenderer::actor);
        event.registerEntityRenderer(ModContent.RUIJERD.get(), dev.joblessreincarnation.client.epic.RoaBaseRenderer::ruijerd);
        event.registerEntityRenderer(ModContent.ROWIN_MIGURDIA.get(), dev.joblessreincarnation.client.epic.RoaBaseRenderer::migurd);
        event.registerEntityRenderer(ModContent.ROKUS_MIGURDIA.get(), dev.joblessreincarnation.client.epic.RoaBaseRenderer::migurd);
        event.registerEntityRenderer(ModContent.ROKARI_MIGURDIA.get(), dev.joblessreincarnation.client.epic.RoaBaseRenderer::migurd);
        event.registerEntityRenderer(ModContent.MIGURD_VILLAGER_GIRL.get(), dev.joblessreincarnation.client.epic.RoaBaseRenderer::migurd);
        event.registerEntityRenderer(ModContent.RIKARISU_GUARD_SNAKE.get(), dev.joblessreincarnation.client.epic.RoaBaseRenderer::guard);
        event.registerEntityRenderer(ModContent.RIKARISU_GUARD_BOAR.get(), dev.joblessreincarnation.client.epic.RoaBaseRenderer::guard);
        event.registerEntityRenderer(ModContent.ROA_GHISLAINE.get(), dev.joblessreincarnation.client.epic.RoaBaseRenderer::actor);
        event.registerEntityRenderer(ModContent.PHILIP_BOREAS.get(), dev.joblessreincarnation.client.epic.RoaBaseRenderer::host);
        event.registerEntityRenderer(ModContent.SAUROS_BOREAS.get(), dev.joblessreincarnation.client.epic.RoaBaseRenderer::host);
        event.registerEntityRenderer(ModContent.TOWNSFOLK.get(), dev.joblessreincarnation.client.npc.TownsfolkRenderer::new);
    }

    private void registerHud(RegisterGuiLayersEvent event) {
        NpcDialogueClient.reserveNarrationSpace(event);
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "roa_years"),
                dev.joblessreincarnation.client.omen.RoaYearsClient::render);
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "npc_narration"), NpcDialogueClient::renderNarration);
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "graduation_chant"), GraduationChantHud::render);
        event.registerBelow(net.neoforged.neoforge.client.gui.VanillaGuiLayers.CAMERA_OVERLAYS, ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "icicle_cold"), IcicleColdOverlay::render);
        event.registerAbove(net.neoforged.neoforge.client.gui.VanillaGuiLayers.HOTBAR, ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "spell_recall"), SpellRecallBar::render);
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "mana"), ManaHud::render);
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "mana_reading"), ManaReadingPanel::render);
        event.registerAbove(net.neoforged.neoforge.client.gui.VanillaGuiLayers.BOSS_OVERLAY, ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "boss_bars"), dev.joblessreincarnation.client.boss.BossBarHud::render);
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "turning_point_countdown"),
                dev.joblessreincarnation.client.turn.TurningPointCountdown::render);
        event.registerAboveAll(ResourceLocation.fromNamespaceAndPath(JoblessReincarnation.MOD_ID, "turning_point"),
                dev.joblessreincarnation.client.turn.TurningPointClient::render);
    }

    private void registerScreens(RegisterMenuScreensEvent event) {
        event.register(ModContent.TRAINING_BOARD_MENU.get(), TrainingBoardScreen::new);
    }

    private void registerItemExtensions(RegisterClientExtensionsEvent event) {
        event.registerItem(new WandClientExtensions(), ModContent.TRAINING_STAFF.get(), ModContent.AQUA_HEARTIA.get());
        var reading = new TomeReading();
        for (var spell : dev.joblessreincarnation.magic.SpellCatalog.values()) if(spell.tomeItem()!=null) event.registerItem(reading, spell.tomeItem());
    }
}
