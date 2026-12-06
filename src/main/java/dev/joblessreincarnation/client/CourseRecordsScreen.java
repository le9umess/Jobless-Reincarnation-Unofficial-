package dev.joblessreincarnation.client;

import dev.joblessreincarnation.client.graduation.GraduationInviteScreen;
import dev.joblessreincarnation.client.dialogue.NpcDialogueClient;
import dev.joblessreincarnation.network.CourseRecordsRequestPayload;
import dev.joblessreincarnation.network.CourseRecordsResponsePayload;
import dev.joblessreincarnation.network.GraduationAnswerPayload;
import dev.joblessreincarnation.network.GraduationAnswerPayload.Action;
import dev.joblessreincarnation.npc.GraduationView;
import dev.joblessreincarnation.training.CourseRecordSnapshot;
import dev.joblessreincarnation.worldgen.buena.VillageAbsence;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Objects;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;
import org.jetbrains.annotations.Nullable;

/** The player's course records and graduation appointment, as reported by the server. */
public final class CourseRecordsScreen extends Screen implements JournalPage {
    private static final String KEY = "screen.jobless_reincarnation.journal.courses.";
    private static final int INK = 0x493D2F;
    private static final int MUTED = 0x77654E;
    private static final int ACCENT = 0x36798D;
    private static final int GREEN = 0x527854;
    private static final int WARNING = 0x834622;
    private static final int ROW_GAP = 4;
    private static int nextNonce;
    private static CourseRecordsScreen activeScreen;

    private @Nullable Component absenceText;
    private @Nullable VillageAbsenceBanner absenceBanner;
    private final LocalPlayer owner;
    private final ClientLevel world;
    private final EnumMap<Page, CourseRow> rows = new EnumMap<>(Page.class);
    private final List<DetailLine> detailLines = new ArrayList<>();
    private Page browsed = Page.WATER_BOLT;
    private final CourseNotesSync sync = new CourseNotesSync();
    private int requestedInviteId;
    private Bounds openButtonBounds;
    private boolean openingGraduation;
    private int left, top, panelWidth, panelHeight, bodyTop, bodyBottom, navX, navWidth, detailX, detailWidth;
    private int rowHeight, navScroll, maximumNavScroll, scroll, maximumScroll;
    private Button refreshButton, doneButton, graduationButton;
    private JournalTabs tabs;

    private enum Page {
        WATER_BOLT("water"), FIRE_BALL("fire"), SWORD("sword"), ICICLE_FIELD("icicle"), GRADUATION("graduation");

        final String key;
        Page(String key) { this.key = key; }
        Component title() { return text(key + ".title"); }
    }

    private enum AppointmentButton {
        OPEN("open_invite", Action.REINVITE), ACCEPT("accept", Action.ACCEPT),
        RESCHEDULE("reinvite", Action.ACCEPT), CONTINUE("reinvite", Action.REBOOK), CANCEL("cancel", Action.CANCEL);

        final String key;
        final Action action;
        AppointmentButton(String key, Action action) { this.key = key; this.action = action; }
    }

    public CourseRecordsScreen() {
        super(text("title"));
        owner = Minecraft.getInstance().player;
        world = Minecraft.getInstance().level;
    }

    @Override
    protected void init() {
        // The journal's tabs replace the old title and the way back to the spells.
        panelWidth = Math.min(440, width - 16);
        panelHeight = Math.min(286, height - 12);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        bodyBottom = top + panelHeight - 50;
        absenceText = validOwner() ? VillageAbsence.banner(owner) : null;
        absenceBanner = VillageAbsenceBanner.measure(font, absenceText, panelWidth - 30,
                bodyBottom - (top + 36), 32);
        bodyTop = absenceBanner == null ? top + 42 : top + 36 + absenceBanner.height();
        if (absenceBanner != null) absenceBanner.addAction(this, left + 15, top + 34, panelWidth - 30, this::addRenderableWidget);
        navX = left + 12;
        navWidth = Math.min(132, Math.max(100, panelWidth / 3 - 6));
        detailX = left + navWidth + 26;
        detailWidth = panelWidth - navWidth - 38;
        int pages = Page.values().length;
        rowHeight = Math.clamp((bodyBottom - bodyTop - (pages - 1) * ROW_GAP) / pages, 24, 34);
        maximumNavScroll = Math.max(0, pages * (rowHeight + ROW_GAP) - ROW_GAP - (bodyBottom - bodyTop));
        navScroll = Math.clamp(navScroll, 0, maximumNavScroll);
        rows.clear();
        for (Page course : Page.values()) {
            CourseRow row = new CourseRow(course, navX,
                    bodyTop + course.ordinal() * (rowHeight + ROW_GAP) - navScroll, navWidth, rowHeight);
            rows.put(course, addWidget(row));
        }
        graduationButton = addRenderableWidget(Button.builder(Component.empty(), button -> answerGraduation())
                .bounds(detailX, bodyBottom - 20, Math.min(112, detailWidth), 20).build());
        tabs = new JournalTabs(font, left, top, panelWidth, 0, JournalTabs.Tab.COURSES, this::addRenderableWidget);
        int buttonY = top + panelHeight - 42;
        refreshButton = addRenderableWidget(Button.builder(text("refresh"), button -> requestSnapshot(false))
                .bounds(left + 12, buttonY, 92, 20).build());
        doneButton = addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> onClose())
                .bounds(left + panelWidth - 76, buttonY, 64, 20).build());
        boolean resizing = activeScreen == this;
        activeScreen = this;
        if (resizing) refreshRowsAndDetails();
        else requestSnapshot(false);
        setInitialFocus(rows.get(browsed));
        ensureNavVisible(rows.get(browsed));
    }

    public static void receive(CourseRecordsResponsePayload payload) {
        CourseRecordsScreen screen = activeScreen;
        if (screen == null || screen.minecraft == null || screen.minecraft.screen != screen
                || !screen.validOwner() || !screen.sync.receive(payload)) return;
        screen.openingGraduation = false;
        GraduationInviteScreen.observe(screen.owner, payload.graduation());
        NpcDialogueClient.observeGraduation(payload.graduation());
        screen.refreshRowsAndDetails();
    }

    public static void treeNoticeChanged() {
        var screen = activeScreen;
        if (screen == null || !screen.validOwner() || screen.minecraft.screen != screen) return;
        // Supersede any read sent before the private notice. Its stage may still describe the walk.
        screen.requestSnapshot(true);
        screen.refreshRowsAndDetails();
    }

    private void requestSnapshot(boolean keepVisible) {
        if (!validOwner()) return;
        boolean wasOverdue = sync.overdue();
        sync.request(allocateNonce(), keepVisible);
        if (!keepVisible || wasOverdue) refreshRowsAndDetails();
        PacketDistributor.sendToServer(new CourseRecordsRequestPayload(sync.nonce()));
    }

    private static int allocateNonce() {
        if (++nextNonce == 0) nextNonce++;
        return nextNonce;
    }

    private void refreshRowsAndDetails() {
        rebuildDetails();
        for (CourseRow row : rows.values()) row.refresh();
    }

    private boolean validOwner() {
        return minecraft != null && owner != null && minecraft.player == owner && minecraft.level == world
                && owner.isAlive() && !owner.isRemoved() && !owner.isSpectator();
    }

    private boolean ready() { return sync.latest() != null; }

    @Override
    public Component getNarrationMessage() {
        Component narration = sync.overdue() ? title.copy().append("\n").append(text("failed")) : super.getNarrationMessage();
        return absenceText == null ? narration : narration.copy().append("\n").append(absenceText);
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void tick() {
        if (!validOwner()) {
            onClose();
            return;
        }
        if (!Objects.equals(absenceText, VillageAbsence.banner(owner))
                || (absenceBanner != null && absenceBanner.actionAvailabilityChanged())) {
            rebuildWidgets();
            return;
        }
        switch (sync.tick()) {
            case WAIT -> {}
            case REFRESH -> requestSnapshot(true);
            case RETRY -> {
                // Keep the last snapshot and nonce. A delayed first reply and a retry can each complete the read.
                refreshRowsAndDetails();
                PacketDistributor.sendToServer(new CourseRecordsRequestPayload(sync.nonce()));
            }
        }
    }

    @Override
    public void removed() {
        if (activeScreen == this) activeScreen = null;
        requestedInviteId = 0;
        if (minecraft == null || !(minecraft.screen instanceof JournalPage)) JournalInput.closing();
        super.removed();
    }

    private void browse(Page course) {
        if (!ready()) return;
        boolean enteringGraduation = course == Page.GRADUATION && browsed != course;
        browsed = course;
        if (course != Page.GRADUATION) {
            requestedInviteId = 0;
            openingGraduation = false;
        }
        if (enteringGraduation) {
            openingGraduation = true;
            requestSnapshot(true);
        }
        scroll = 0;
        rebuildDetails();
    }

    @Override
    public void setFocused(GuiEventListener listener) {
        super.setFocused(listener);
        if (listener instanceof CourseRow row) ensureNavVisible(row);
    }

    private void setNavScroll(int value) {
        navScroll = Math.clamp(value, 0, maximumNavScroll);
        for (CourseRow row : rows.values())
            row.setY(bodyTop + row.course.ordinal() * (rowHeight + ROW_GAP) - navScroll);
    }

    private void ensureNavVisible(CourseRow row) {
        if (row == null) return;
        int rowTop = row.course.ordinal() * (rowHeight + ROW_GAP);
        int viewportHeight = bodyBottom - bodyTop;
        if (rowTop < navScroll) setNavScroll(rowTop);
        else if (rowTop + rowHeight > navScroll + viewportHeight)
            setNavScroll(rowTop + rowHeight - viewportHeight);
    }

    private boolean inNavigation(double mouseX, double mouseY) {
        return mouseX >= navX && mouseX < navX + navWidth + 6 && mouseY >= bodyTop && mouseY < bodyBottom;
    }

    private CourseRecordSnapshot lesson(Page page) {
        CourseRecordsResponsePayload response = sync.latest();
        return switch (page) {
            case WATER_BOLT -> response.water();
            case FIRE_BALL -> response.fire();
            case SWORD -> response.sword();
            case ICICLE_FIELD -> response.icicle();
            case GRADUATION -> throw new IllegalArgumentException("Graduation has its own appointment record");
        };
    }

    private void rebuildDetails() {
        detailLines.clear();
        AppointmentButton choice = appointmentButton();
        graduationButton.visible = choice != null && !openingGraduation;
        graduationButton.active = graduationButton.visible && !sync.overdue();
        if (choice != null) {
            graduationButton.setMessage(text("graduation.button." + choice.key));
        } else if (getFocused() == graduationButton) {
            setFocused(rows.get(browsed));
        }
        int y = 0;
        if (!validOwner()) y = addDetail(text("failed"), MUTED, y);
        else if (!ready() || openingGraduation && !sync.overdue())
            y = addDetail(text(sync.overdue() ? "failed" : "loading"), MUTED, y);
        else if (browsed == Page.GRADUATION) {
            GraduationView view = sync.latest().graduation();
            String stage = graduationStage(view.stage());
            y = addDetail(browsed.title(), INK, y) + 4;
            y = addDetail(text("status", graduationStatus(view)), ACCENT, y) + 6;
            var tree = NpcDialogueClient.waitingTree(view);
            if (tree != null)
                y = addDetail(text("graduation.next.waiting_at_tree", tree.getX(), tree.getY(), tree.getZ()), MUTED, y);
            else if (view.stage() == GraduationView.Stage.BOOKED || view.stage() == GraduationView.Stage.RETURNING_BOOKED)
                y = addDetail(text("graduation.next.2", view.dayLabel()), MUTED, y);
            else if (view.stage() == GraduationView.Stage.MET_UNAVAILABLE)
                y = addDetail(text("graduation.next.no_teacher"), MUTED, y);
            else if (view.stage() == GraduationView.Stage.RETURNING_REBOOK)
                y = addDetail(text("graduation.next.met_rebook"), MUTED, y);
            else
                y = addDetail(text("graduation.next." + stage), MUTED, y);
            if (view.teacherReturning())
                y = addDetail(text("graduation.next.returning"), MUTED, y + 3);
        } else {
            CourseRecordSnapshot record = lesson(browsed);
            y = addDetail(browsed.title(), INK, y) + 4;
            y = addDetail(text("status", statusComponent(record)), ACCENT, y) + 6;
            switch (record.course()) {
                case WATER_BOLT -> y = waterDetails(record, y);
                case FIRE_BALL -> y = fireDetails(record, y);
                case SWORD -> y = swordDetails(record, y);
                case ICICLE_FIELD -> {
                    y=factCount(y,"ice",record.primary(),record.primaryTarget());
                    y=fact(y,"nova",record.secondary()>0);
                    y=addDetail(text("icicle.next."+record.stage()),MUTED,y+4);
                }
            }
            y += 5;
            y = addDetail(text("note"), MUTED, y);
        }
        maximumScroll = Math.max(0, y - (detailBottom() - bodyTop));
        scroll = Math.clamp(scroll, 0, maximumScroll);
    }

    private int detailBottom() {
        return graduationButton.visible ? graduationButton.getY() - 4 : bodyBottom;
    }

    private static String graduationStage(GraduationView.Stage stage) {
        return switch (stage) {
            case UNAVAILABLE -> "unavailable";
            case NO_TEACHER -> "no_teacher";
            case CALENDAR_UNAVAILABLE -> "calendar_unavailable";
            case LOCKED -> "0";
            case READY -> "ready";
            case INVITED -> "1";
            case POSTPONED -> "postponed";
            case BOOKED -> "2";
            case WAIT_DAWN -> "before_dawn";
            case AT_HOME -> "at_home";
            case EN_ROUTE -> "on_way";
            case DELAYED -> "delayed";
            case AT_GATE -> "3";
            case LAPSED -> "4";
            case TEACHER_LATE -> "5";
            case MET, MET_UNAVAILABLE -> "6";
            case MET_REBOOK -> "met_rebook";
            case EXCURSION -> "excursion";
            case READY_TO_DEMO -> "ready_to_demo";
            case DEMONSTRATING -> "demonstrating";
            case RETURNING, RETURNING_BOOKED, RETURNING_REBOOK -> "returning";
            case DEMONSTRATION_SEEN -> "demonstration_seen";
            case EXAMINING -> "examining";
            case GIFT_PENDING -> "gift_pending";
            case PASSED -> "passed";
        };
    }

    private static Component graduationStatus(GraduationView view) {
        if (NpcDialogueClient.waitingTree(view) != null) return text("graduation.stage.waiting_at_tree");
        // No compatible village shares the closed title with LOCKED, and has a different next step.
        String status = view.stage() == GraduationView.Stage.UNAVAILABLE ? "0" : graduationStage(view.stage());
        return text("graduation.stage." + status);
    }

    private AppointmentButton appointmentButton() {
        if (browsed != Page.GRADUATION || !ready()) return null;
        return switch (sync.latest().graduation().stage()) {
            case INVITED -> AppointmentButton.OPEN;
            case POSTPONED -> AppointmentButton.ACCEPT;
            case LAPSED, TEACHER_LATE -> AppointmentButton.RESCHEDULE;
            case MET_REBOOK, DEMONSTRATION_SEEN, RETURNING_REBOOK -> AppointmentButton.CONTINUE;
            case BOOKED, WAIT_DAWN, AT_HOME, EN_ROUTE, DELAYED, AT_GATE, RETURNING_BOOKED -> AppointmentButton.CANCEL;
            default -> null;
        };
    }

    private void answerGraduation() {
        AppointmentButton choice = appointmentButton();
        if (choice == null || !graduationButton.active || !validOwner() || minecraft.screen != this
                || !sync.beginAction(Util.getMillis())) return;
        long revision = sync.latest().graduation().revision();
        requestedInviteId = choice == AppointmentButton.OPEN ? allocateNonce() : 0;
        if (choice == AppointmentButton.OPEN) openButtonBounds = bounds(graduationButton);
        PacketDistributor.sendToServer(new GraduationAnswerPayload(choice.action, revision, requestedInviteId));
        // Both packets use the same ordered connection. The reply includes the actual state even after a stale action.
        requestSnapshot(false);
    }

    public int inviteRequestId() {
        return validOwner() && browsed == Page.GRADUATION ? requestedInviteId : 0;
    }

    public boolean repeatsOpenClick(double x, double y) {
        Bounds b = openButtonBounds;
        return b != null && sync.guardingDoubleClick(Util.getMillis())
                && x >= b.x && x < b.x + b.width && y >= b.y && y < b.y + b.height;
    }

    public void returningFromInvite() { sync.guardAfterAction(Util.getMillis()); }

    private int waterDetails(CourseRecordSnapshot record, int y) {
        y = fact(y, "learned", record.stage() != 0);
        y = factCount(y, "casts", record.primary(), record.primaryTarget());
        y = factCount(y, "targets", record.secondary(), record.secondaryTarget());
        y = fact(y, "shaped", record.flag());
        y = fact(y, "card", record.completed());
        return addDetail(text("next." + waterNext(record)), MUTED, y + 4);
    }

    private int fireDetails(CourseRecordSnapshot record, int y) {
        y = fact(y, "learned", record.stage() != 0);
        y = factCount(y, "casts", record.primary(), record.primaryTarget());
        y = factCount(y, "targets", record.secondary(), record.secondaryTarget());
        return addDetail(text("next." + fireNext(record)), MUTED, y + 4);
    }

    private int swordDetails(CourseRecordSnapshot record, int y) {
        y = factCount(y, "hits", record.primary(), record.primaryTarget());
        y = fact(y, "recognized", record.completed());
        return addDetail(text("next." + swordNext(record)), MUTED, y + 4);
    }

    private int fact(int y, String key, boolean value) {
        return addDetail(text("fact." + key, text(value ? "yes" : "no")), MUTED, y);
    }

    private int factCount(int y, String key, int value, int target) {
        return addDetail(text("fact." + key, value, target), MUTED, y);
    }

    private String waterNext(CourseRecordSnapshot r) {
        if (r.completed()) return "done";
        if (r.stage() == 0) return "water_learn";
        if (r.primary() < r.primaryTarget()) return "water_cast";
        if (r.secondary() < r.secondaryTarget()) return "water_target";
        if (!r.flag()) return "water_shape";
        return "water_card";
    }

    private String fireNext(CourseRecordSnapshot r) {
        if (r.completed()) return "done";
        if (r.stage() == 0) return "fire_learn";
        if (r.primary() < r.primaryTarget()) return "fire_cast";
        return "fire_target";
    }

    private String swordNext(CourseRecordSnapshot r) {
        if (r.completed()) return "done";
        return switch (r.stage()) {
            case 0 -> "sword_start";
            case 1 -> "sword_practice";
            default -> "sword_recognize";
        };
    }

    private String statusKey(CourseRecordSnapshot r) {
        return switch (r.course()) {
            case WATER_BOLT -> switch (r.stage()) {
                case 0 -> "water_unlearned";
                case 1 -> "water_cast";
                case 2 -> "water_distance";
                case 3 -> "water_shape";
                case 4 -> "water_claim";
                default -> "done";
            };
            case FIRE_BALL -> switch (r.stage()) {
                case 0 -> "fire_unlearned";
                case 1 -> "fire_cast";
                case 2 -> "fire_distance";
                default -> "done";
            };
            case ICICLE_FIELD -> "icicle.stage."+r.stage();
            case SWORD -> switch (r.stage()) {
                case 0 -> "sword_unstarted";
                case 1 -> "sword_practice";
                case 2 -> "sword_ready";
                default -> "done";
            };
        };
    }

    private Component statusComponent(CourseRecordSnapshot record) {
        return text(statusKey(record));
    }

    private int addDetail(Component component, int color, int y) {
        for (FormattedCharSequence line : JournalText.split(font.getSplitter(), component, Math.max(20, detailWidth - 10))) {
            detailLines.add(new DetailLine(line, y, color));
            y += 11;
        }
        return y;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (!validOwner() || !owner.connection.getConnection().isConnected()) return;
        super.render(graphics, mouseX, mouseY, partialTick);
        if (absenceBanner != null) absenceBanner.render(graphics, font, left + 15, top + 34, panelWidth - 30);
        graphics.enableScissor(navX, bodyTop, navX + navWidth, bodyBottom);
        for (CourseRow row : rows.values()) row.render(graphics, mouseX, mouseY, partialTick);
        graphics.disableScissor();
        tabs.renderName(graphics, font);
        if (sync.overdue() && ready())
            graphics.drawString(font, text("failed"), left + 15, top + panelHeight - 19, WARNING, false);
        int bottom = detailBottom();
        graphics.enableScissor(detailX, bodyTop, detailX + detailWidth, bottom);
        for (DetailLine line : detailLines) {
            int y = bodyTop + line.y - scroll;
            if (y + font.lineHeight > bodyTop && y < bottom)
                graphics.drawString(font, line.text, detailX, y, line.color, false);
        }
        graphics.disableScissor();
        drawScrollbar(graphics, navX + navWidth + 3, bodyBottom, navScroll, maximumNavScroll);
        drawScrollbar(graphics, detailX + detailWidth - 4, bottom, scroll, maximumScroll);
    }

    private void drawScrollbar(GuiGraphics graphics, int x, int bottom, int value, int maximum) {
        if (maximum <= 0) return;
        int trackHeight = bottom - bodyTop;
        int thumb = Math.max(12, trackHeight * trackHeight / (trackHeight + maximum));
        int thumbY = bodyTop + (trackHeight - thumb) * value / maximum;
        graphics.fill(x, bodyTop, x + 2, bottom, 0xFFCFBC99);
        graphics.fill(x, thumbY, x + 2, thumbY + thumb, 0xFF8C7554);
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, 0x850B1018);
        graphics.fill(left + 3, top + 3, left + panelWidth + 3, top + panelHeight + 3, 0x80000000);
        graphics.fill(left, top, left + panelWidth, top + panelHeight, 0xFF624735);
        graphics.fill(left + 3, top + 3, left + panelWidth - 3, top + panelHeight - 3, 0xFFA07950);
        graphics.fill(left + 7, top + 7, left + panelWidth - 7, top + panelHeight - 7, 0xFFE5D5B3);
        graphics.fill(left + 10, top + 10, left + panelWidth - 10, top + panelHeight - 10, 0xFFF3E7CA);
        graphics.fill(left + 15, top + 32, left + panelWidth - 15, top + 33, 0xFFBEA780);
        graphics.fill(detailX - 8, bodyTop, detailX - 7, bodyBottom, 0xFFCEBA95);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (inNavigation(mouseX, mouseY)) {
            setNavScroll(navScroll - (int) Math.round(scrollY * (rowHeight + ROW_GAP)));
            return true;
        }
        if (mouseX >= detailX && mouseX < detailX + detailWidth && mouseY >= bodyTop && mouseY < bodyBottom) {
            scroll = Math.clamp(scroll - (int) Math.round(scrollY * 22), 0, maximumScroll);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_PAGE_DOWN || keyCode == GLFW.GLFW_KEY_PAGE_UP) {
            int step = Math.max(11, detailBottom() - bodyTop - 11);
            scroll = Math.clamp(scroll + (keyCode == GLFW.GLFW_KEY_PAGE_DOWN ? step : -step), 0, maximumScroll);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_HOME || keyCode == GLFW.GLFW_KEY_END) {
            scroll = keyCode == GLFW.GLFW_KEY_HOME ? 0 : maximumScroll;
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    public record Bounds(int x, int y, int width, int height) {}
    public Bounds courseBounds(CourseRecordSnapshot.Course course) { return bounds(rows.get(Page.valueOf(course.name()))); }
    public Bounds refreshBounds() { return bounds(refreshButton); }
    public Bounds backBounds() { return bounds(tabs.button(JournalTabs.Tab.SPELLS)); }
    public Bounds doneBounds() { return bounds(doneButton); }
    public boolean hasResponse() { return ready(); }
    public int detailScroll() { return scroll; }
    public int maxDetailScroll() { return maximumScroll; }

    private static Bounds bounds(Button button) {
        return new Bounds(button.getX(), button.getY(), button.getWidth(), button.getHeight());
    }

    private static Component text(String key, Object... args) { return Component.translatable(KEY + key, args); }
    private record DetailLine(FormattedCharSequence text, int y, int color) {}

    private final class CourseRow extends Button {
        private final Page course;
        private Component stage = text("loading");

        CourseRow(Page course, int x, int y, int width, int height) {
            super(x, y, width, height, Component.empty(), ignored -> browse(course), DEFAULT_NARRATION);
            this.course = course;
            refresh();
        }

        void refresh() {
            active = ready();
            if (!ready()) stage = text(sync.overdue() ? "failed" : "loading");
            else if (course == Page.GRADUATION)
                stage = text("status", graduationStatus(sync.latest().graduation()));
            else stage = text("status", statusComponent(lesson(course)));
            Component summary = text("row", course.title(), stage);
            if (sync.overdue()) {
                // The tooltip and narrator retain the last confirmed status alongside the timeout.
                stage = text("sync_failed");
                if (ready()) summary = summary.copy().append("\n").append(stage);
            }
            setMessage(summary);
            setTooltip(Tooltip.create(getMessage()));
        }

        @Override
        protected boolean clicked(double mouseX, double mouseY) {
            return inNavigation(mouseX, mouseY) && super.clicked(mouseX, mouseY);
        }

        @Override
        public boolean isMouseOver(double mouseX, double mouseY) {
            return inNavigation(mouseX, mouseY) && super.isMouseOver(mouseX, mouseY);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            int x = getX(), y = getY();
            boolean intersects = y < bodyBottom && y + getHeight() > bodyTop;
            if (!intersects) return;
            boolean current = course == browsed;
            int edge = isFocused() ? 0xFF36798D : current ? 0xFF90764E : 0xFFD3BD97;
            graphics.fill(x, y, x + getWidth(), y + getHeight(), edge);
            graphics.fill(x + 1, y + 1, x + getWidth() - 1, y + getHeight() - 1,
                    isHoveredOrFocused() ? 0xFFF4E5C5 : current ? 0xFFF9ECCF : 0xFFE9D9B7);
            if (current) graphics.fill(x + 1, y + 1, x + 3, y + getHeight() - 1, GREEN);
            int textX = x + 8, textY = y + (getHeight() - 24) / 2;
            boolean stale = sync.overdue();
            renderScrollingString(graphics, font, course.title(), textX, textY,
                    x + getWidth() - 8, textY + 11, active ? INK : MUTED);
            renderScrollingString(graphics, font, stage, textX, textY + 12,
                    x + getWidth() - 8, textY + 23, stale ? WARNING : MUTED);
        }
    }
}
