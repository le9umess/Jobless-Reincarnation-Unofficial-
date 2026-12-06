# Jobless Reincarnation · 无职转生

An unofficial, free fan mod that brings the childhood chapter of *Mushoku Tensei* (無職転生) to Minecraft:
growing up in Buena Village, learning magic from Roxy and the sword from Paul, and meeting Sylphiette.

非官方的免费同人模组：在 Minecraft 里经历《无职转生》的幼年篇，在布耶纳村长大，跟洛琪希学魔术、跟保罗学剑，
认识希露菲。

Version 0.4.0: Fittoa Region, refreshed Buena Village, townsfolk, dialogues, Diary, standalone Cumulonimbus, and village container loot. 版本 0.4.0：菲托亚领地、新版布耶纳村、村内普通居民、四角色交谈框、日记、考场外豪雷积雨云与全村容器奖励。

## What is in 0.4.0 / 0.4.0 有什么

- **New in 0.4.0.**
  - **"Fittoa Region" world type & refreshed Buena Village.** Creating a world still defaults to vanilla "Default", while
    "Create New World -> World -> World Type" now offers **`Fittoa Region`** to start at Buena Village on the Fittoa
    meadows under standard world settings, with terrain beyond the starting area generating normally from the seed.
    Newly generated Buena Villages feature a refreshed layout, updated interiors, nighttime public street lamps, and
    smoother starting-meadow slopes. Worlds without Buena Village (for example, Generate Structures off, worlds created
    before installing the mod, or standard seeds where no site was found) show a one-time notice and a banner in the
    **Magic Journal**; in singleplayer, the banner includes a **"New Fittoa World"** button that saves and exits to
    Create New World with "Fittoa Region" and your current seed preselected (leaving your original world intact).
  - **Buena Village townsfolk.** Newly generated Buena Villages now have ambient ordinary residents — Townsman,
    Townswoman, Child, and a passing Traveler — strolling around the well plaza, farms, watermill, and lanes alongside
    the five named characters. They glance toward passing players and do not take ordinary damage (not vanilla villagers:
    no trading, breeding, zombie conversion, dialogue, or quests yet).
  - **Buena Village container loot & Greyrat House items.** Newly generated 0.4.0 Buena Villages populate all **89
    openable village containers (39 chests and 50 barrels)**: **87 containers** roll across three loot tiers matched to
    each building and room across cottages, the well plaza, farmhouses, the watermill, Rawls' cabin, the watchtower, and
    ordinary Greyrat House rooms (68 tier-1 including all 50 barrels, 16 tier-2, and 3 tier-3) with practical supplies,
    Asura Kingdom coins circulated across Fittoa (**Asura Copper Coin**, **Asura Large Copper Coin**, **Asura Silver
    Coin**), and local keepsakes (**Dried Vatirus Bundle**, **Asuran Flour Sack**, **Plain Linen Handkerchief**). Newly
    reserved 0.4.0 Greyrat Houses also keep **2 dedicated chests** (leaving bookshelves untouched, while the house's
    other 7 chests and 11 barrels join the tiered pool): the upstairs bedroom **birthday chest** holds **Paul's Gift
    Sword** (iron-sword tier with a dedicated 3D held model and Epic Fight iron-sword combat profile; usable in regular
    combat, while Paul's sword lesson and dummy hits still require the Practice Wooden Sword), a **Practice Wooden
    Sword**, an **Apprentice Wand**, and a **Scorched Practice Board**; the ground-floor **living room chest (map and
    notes)** holds the **Greyrat Map Scroll** and **Roxy's Lesson Notes** (a 5-page vanilla written book rendered in the
    client's active language).
  - **Dialogue boxes for Paul, Zenith, Lilia, and Sylphie, plus the Diary.** Following Roxy's dialogue box from 0.3.0,
    **Paul, Zenith, Lilia, and Sylphie** now all use bottom-of-screen dialogue boxes with portraits and nameplate emblems
    without pausing the game, including Sylphie's water-lesson dialogue (the 10-second demonstration window starts only
    after choosing "Watch this") and two-page narration under the tree. After choosing what your family calls you, you
    receive a physical **Diary** item (synced with the **Diary** tab in the Magic Journal) that records story milestones
    page by page with a toggleable corner toast ("A new diary page") and next-step hints.
  - **Standalone Cumulonimbus & wand-tip charging.** Players who have passed Roxy's graduation exam (including upgraded
    0.3.0 graduates) can now cast **Cumulonimbus** outside the exam site: select it in the Magic Journal or place it on
    the 9-slot Recall bar, then hold use with the **Apprentice Wand** while not crouching (~4 s chant, 50 mana, cannot
    be overdrawn; crouch and release to cancel). Condensing mist, a miniature storm core, and small arcs appear at the
    wand tip for the caster (softened when Minecraft's "Options -> Accessibility Settings... -> Hide Lightning Flashes"
    is on). Releasing gathers a local storm cloud (~2 s forming, ~9 s heavy rain in a 16-block radius) and calls down up
    to 3 lightning strikes (up to 6 damage each) prioritizing open-sky hostiles while sparing named residents, Buena
    townsfolk, and your own pets, and respecting server PvP and team friendly-fire rules; it does not change global
    weather, start fires, or break blocks.
  - **Graduation exam & client setting fixes.** Fixed graduation-exam blockers where entities obstructed Roxy's path or
    Earth Fortress site and horse-escort edge cases; also fixed the client-only issue present since 0.1.0 where saving
    Epic Fight's settings turned "First-person Model" (`first_person_model`) off.
- **Buena Village.** In "Fittoa Region" worlds (or standard worlds where a suitable site is found), one Buena Village
  is built into the terrain: the Greyrat home with Paul's sparring ground beside its yard, the well plaza, a watermill
  on the stream, fields, cottages, Rawls' cabin by the forest, and a watchtower. Existing 0.3.0 villages and earlier
  homestead saves keep their original layouts untouched.
- **Five named characters & village townsfolk.** Paul, Zenith, Lilia, and Roxy live in the Greyrat home; Sylphie waits
  under the big tree on the hill — each with custom models, Epic Fight animations, blinking, and dedicated portrait
  dialogue boxes — alongside Buena Village's ambient townsfolk in newly generated 0.4.0 villages.
- **What should they call you?** The first time you join a world, choose how the family addresses you: Rudy, your game
  name, or a name of your own (up to 16 characters). You can change it later in the Magic Journal.
- **Magic with Roxy & Graduation Exam.** Ten spells in total: eight learned from tomes (Water Ball, Water Shield, Earth
  Wall, Air Burst, Healing, Fire Ball, Mire, and Stone Cannon), Icicle Field taught in person by Roxy, and Saint-tier
  water magic Cumulonimbus unlocked by passing Roxy's Graduation Exam outside the village (awarding the Migurd Amulet).
  Practice strengthens your spells, and Water Ball, Fire Ball, and Stone Cannon evolve through three forms as you master
  them. Mana appears as a crystal in the corner of the screen; pick spells from the Recall bar, and overdraw one more
  spell at a price when running short (except Cumulonimbus).
- **The sword with Paul & Sparring.** Train with a Practice Wooden Sword to awaken battle aura and learn the first
  technique of three schools — Arm Strike (Sword God style), Flow (Water God style), and Tear Pouch (North God style) —
  plus Longsword of Light. Challenge Paul to a two-phase sparring match inside a ring on the ground (sword only in phase
  one, magic allowed in phase two); his sparring strikes stop short of killing you, and if you lose he helps you up.
- **Also:** the Mana Reader, practice dummy, Greyrat bookshelf guides, an over-the-shoulder combat view in Epic Fight's
  combat mode (configurable), a built-in brass hotbar/HUD resource pack (on by default), and first-person arm animations
  through Punchy!.
- **In development (not in 0.4.0):** Fortress City of Roa and subsequent chapters are currently in development and are
  not included in 0.4.0.

- **0.4.0 新增**：
  - **「菲托亚领地」世界类型与新版布耶纳村**：新建世界默认仍是原版「默认」；在「创建新的世界 → 世界 → 世界类型」中现可选择 **`菲托亚领地`**，在常规世界设置下于菲托亚草原上的布耶纳村开局，起点区以外的地貌仍随种子正常生成。新版布耶纳村更新了村落布局、建筑内饰、夜间公共街灯与开局草坡过渡。若当前世界没有布耶纳村（例如关闭了「生成结构」、装模组前建档或默认世界未找到村址），进入后会收到一次性提示，**魔术手札**顶部也会显示横幅；单人存档还可通过**「用菲托亚预设新建世界」**保存退出，沿用当前种子打开预选「菲托亚领地」的新建界面（原存档保留不变）。
  - **布耶纳村普通居民**：新建世界生成新版布耶纳村时，水井广场、农田旁、水车坊与民居小巷一带现常驻一批普通居民（男居民、女居民、孩童与过路旅人），与五位剧情角色一起为村庄增添日常烟火气。他们会在各自片区附近缓慢走动、看向路过玩家且不会受伤（非原版村民，暂不提供交易、繁殖、对话或任务）。
  - **布耶纳村容器奖励与格雷拉特家宅物品**：`0.4.0` 新建并生成的新版布耶纳村中，全村 **89 处可开启的容器（39 只箱子与 50 个木桶）**均有收获，其中 **87 处（37 只箱子、50 个木桶）**按民居、水井广场、农舍、水车坊、罗尔斯小屋、瞭望塔与家宅普通房间的用途分为三档随机掉落（一档 68 处含全村 50 桶、二档 16 处、三档 3 处），内含实用物资、菲托亚领地通用的阿斯拉王国钱币（**阿斯拉铜币**、**阿斯拉大铜币**、**阿斯拉银币**）与地方物件（**芭缇尔丝干花束**、**阿斯朗麦粉袋**、**素布手帕**）。升级后首次预约并生成的**格雷拉特家宅**另保留 **2 只专属箱**（书架保持原状，其余 7 只箱子与 11 个木桶亦归入全村随机分档）：二楼卧室的**生日箱**内含**保罗送的真剑**（普通铁剑档位，配独立三维手持模型与史诗战斗同版本铁剑配置；用于常规战斗，不可替代练习木剑开课或击桩）、**练习木剑**、**初学者魔杖**与**焦痕练字木板**；一楼的**起居室箱（地图和讲义）**内含**家藏大陆简图**与 5 页原版成书**《洛琪希的讲义》**（按客户端当前语言显示）。
  - **四位角色的交谈框与日记**：继 0.3.0 洛琪希的对话框之后，**保罗、塞妮丝、莉莉雅、希露菲**也全面接入带立绘与名牌徽记的底部交谈框（不暂停游戏），希露菲的水弹请教在点击「看好了」后才开始 10 秒演示计时并附树下两页专属旁白。选好家人称呼后会自动收到实体**《日记》**（并与魔术手札「日记」标签同步），逐页记录成长历程，附可开关的右上角新页提醒与下一步提示。
  - **考场外豪雷积雨云与杖尖蓄雷**：通过洛琪希毕业考试并学会**豪雷积雨云**的玩家（含 0.3.0 升级档），现可在考场外施放这门水圣级魔术：在魔术手札选为当前术式或放入回想栏后，主手持**初学者魔杖**不蹲下按住使用键咏唱约 4 秒（耗魔 50 点，不可透支；潜行松手取消）。咏唱期间杖尖呈现水汽凝聚、微缩雷云核与细小电弧（仅施法者可见；开启原版「选项 → 辅助功能设置… → 隐藏天空闪烁效果」可收敛亮弧）。松手后在 16 格范围内聚云约 2 秒、降下约 9 秒局部豪雨并劈落最多 3 道落雷（每道最高 6 点伤害），优先击中露天敌对生物，不会劈中剧情住户、普通居民与自己的宠物，对其他玩家遵循服务器 PvP 与友伤规则；不改全局天气、不点火、不毁方块。
  - **毕业考试与客户端设置修复**：修复考试途中实体占位与拴马护送的多处卡点；同时彻底修复自 0.1.0 起在史诗战斗设置中点保存会把「第一人称模型」（`first_person_model`）存成关闭的问题。
- **布耶纳村**：在「菲托亚领地」世界（或默认世界找到合适村址时）生成一座布耶纳村，含格雷拉特家宅与练剑空地、水井广场、水车坊、田地、民居、罗尔斯小屋与瞭望塔。既有 0.3.0 老村庄与早期农庄存档保持原布局不被覆盖。
- **五位剧情人物与普通居民**：保罗、塞妮丝、莉莉雅、洛琪希住在格雷拉特家，希露菲在山丘大树下，均有独立模型、史诗战斗动作、眨眼表现与底部立绘交谈框；0.4.0 新建村庄中还有普通居民常驻村落各处。
- **怎么称呼你**：第一次进入世界时，选家人怎么叫你：鲁迪、游戏名，或者自己起一个（最多 16 个字），之后可在魔术手札里改。
- **跟洛琪希学魔术与毕业考试**：共十种术式：八种从魔法书学（水弹术、水盾术、土壁、冲击波、治疗术、火球术、泥沼、岩炮弹），冰结领域由洛琪希亲自示范，学成后通过村外毕业考试习得水圣级魔术「豪雷积雨云」并获赠米格路德族护身符。水弹术、火球术、岩炮弹随熟练度演化出三种形态；魔力以角落晶体呈现，支持回想栏选术与透支施法（豪雷积雨云不可透支）。
- **跟保罗学剑与对练**：用练习木剑训练并觉醒斗气，习得剑神流·击臂、水神流·流、北神流·落泪弹与光之太刀；与保罗在场地圈内进行两阶段切磋（第一阶段仅限剑术，第二阶段可用魔术），保罗自己的攻击不会致命，落败后他会扶你起来。
- **另外**：测魔晶、练剑木人桩、格雷拉特家书架藏书与导读、史诗战斗肩后战斗视角（可配置开关）、快捷栏与状态栏黄铜内置资源包（默认开启），以及装 Punchy! 后的第一人称手部动作。
- **开发中（不在 0.4.0 里）**：要塞都市罗亚及后续篇章目前正在开发中，尚未包含在 0.4.0 内。

## Requirements / 需要

- Minecraft 1.21.1, NeoForge 21.1.251 or later 21.1.x
- Epic Fight, exactly 21.17.3.1 — client and server
- GeckoLib 4.9.3 or later 4.x — client and server
- Punchy! 3.0 or later — client only; dedicated servers do not need it. 0.1.0 was tested with 3.0 and 3.2a on our own
  machine (single player, and a local dedicated server with two clients); the real-client checks from 0.1.1 through
  0.4.0 used 3.0. Newer versions have not been tested.

The game stops with an error that names the missing mod if any of these is absent.

- Minecraft 1.21.1，NeoForge 21.1.251 或更新的 21.1.x
- 史诗战斗（Epic Fight）必须正好是 21.17.3.1：客户端和服务端都要
- GeckoLib 4.9.3 或更新的 4.x：客户端和服务端都要
- Punchy! 3.0 或更新：只装客户端，专用服不用装。0.1.0 在本机测过 3.0 和 3.2a（单人，以及本机专用服加两个客户端），
  0.1.1 至 0.4.0 的真客户端检查用的都是 3.0；更新的版本没测过

缺少其中任何一个，游戏加载时会报错并写明缺哪个。

## Known limitations / 已知问题和限制

- **Updating from 0.3.0.** The network protocol changed from 40 to 41: update the server and every player together
  (0.3.0 clients are rejected before joining a 0.4.0 server). Back up your worlds first and test on a copy, as worlds
  saved in 0.4.0 are not guaranteed to roll back to 0.3.0. Existing public 0.3.0 Buena Villages keep their original
  layout, five named residents, bookshelves, chest items, player inventory/equipment, spell proficiencies, and
  course/exam progress while silently backfilling completed diary pages; new townsfolk and all 89 village reward
  containers (87 tiered containers plus Greyrat House's 2 dedicated chests) appear only in newly generated 0.4.0
  villages (the two dedicated house chests populate on fresh 0.4.0 village reservations). In multiplayer, village and
  house containers are shared per village while
  later players can still craft the Practice Wooden Sword and Apprentice Wand as usual.
- **Physical Diary right-page scroll.** When a long right-hand page scrolls in the physical Diary, the bottom edge of
  the viewport can occasionally show a half line of text; scrolling and reading still work normally.
- **Default world type vs. "Fittoa Region".** Creating a new world still defaults to vanilla "Default". For a reliable
  start at Buena Village on the Fittoa meadows, choose **"Fittoa Region"** under "Create New World -> World -> World
  Type". In vanilla "Default" worlds, some random seeds may still not generate Buena Village (without Buena Village, or
  with a spawn-egg Roxy, village story and the graduation exam do not trigger), and a graduation excursion may turn back
  early if no open meadow exists within 300 blocks outside the village (you can rebook afterwards).
- **Logging out mid-trip cancels it.** If the examinee logs out on the way to the exam, that trip is canceled; book
  again after logging back in without losing eligibility. In multiplayer, only the student who booked that morning takes
  the exam; others can follow and watch.
- **Casting while jumping or falling.** In combat view, a spell fired at the moment you jump, or while you are falling,
  may not fly exactly where the crosshair points.
- **A stray prompt after closing a menu.** The magic panel sometimes asks you to release the use key; your next press
  works normally.
- **An occasional crash.** In earlier tests, a client that was only watching crashed while a test tool was switching
  windows. It has not happened again, and the cause is not known yet.
- **Earlier Epic Fight client config (pre-0.4.0 only).** The bug where saving Epic Fight settings turned off
  `first_person_model` is fixed in 0.4.0; if an earlier version already saved it as off and you later uninstall this
  mod, turn First-person Model back on in Epic Fight's Model tab and save once.
- **First world creation in vanilla "Default" worlds.** When not using "Fittoa Region", the first creation surveys for a
  village site and may take longer on slower hardware or under load (reopening the world skips the search). Worlds made
  without the mod do not backfill a village.
- **Lightly tested.** Multiplayer for 0.4.0 was verified on a local loopback dedicated server with two real clients
  (including private dialogues, reconnect persistence, and old-client rejection), and earlier builds were tested with up
  to 180 ms simulated latency, but not over the open internet or alongside other world-generation mods.
- **Saves.** For 0.4.0, a real public 0.3.0 village save copy was upgraded, saved, and reloaded on a dedicated server
  with player inventory/equipment, spell proficiencies, course progress, exam invite, five named residents, bookshelves,
  and all 30 existing chests intact. Opening a 0.1.x or 0.2.0 world directly in 0.4.0 has not been tested.

- **从 0.3.0 升级**：联机协议从 40 升到了 41，专用服和每位玩家必须一起更新（0.3.0 客户端会在入服前被拒）。升级前请先备份存档并在副本上测试，用 0.4.0 保存过的世界不保证能退回 0.3.0。既有公开 0.3.0 老布耶纳村保留原布局、五位剧情住户、书架、箱内物品，以及玩家背包、装备、术式熟练度与课程/考试进度，并静默补录已完成的日记页；新版普通居民与全村 89 处容器奖励（含 87 处三档随机容器与格雷拉特家宅 2 只专属箱）只在 0.4.0 新建并生成的村庄里出现（家宅专属箱以升级后首次预约的新版家宅为准）。联机时同村容器由玩家共享一份，后来者仍可照常合成练习木剑与初学者魔杖。
- **实体日记右页滚动边缘**：翻开实体日记且右页正文较长需要滚动时，可视区最底边偶尔会露出半行字，不影响上下滚动阅读。
- **默认世界类型与「菲托亚领地」**：新建世界默认仍是原版「默认」。想稳定在菲托亚草原的布耶纳村开局，请在「创建新的世界 → 世界 → 世界类型」选择**「菲托亚领地」**。若仍使用原版「默认」随机地形，部分种子可能不生成布耶纳村（没有本模组布耶纳村，或洛琪希由刷怪蛋放出时，不触发村庄剧情与毕业考试），村外 300 格内缺少开阔草地时毕业考单趟也可能提前返村（返村后可再约）。
- **考生中途下线**：赴考途中考生下线会取消这一趟出行；重登后可再约，不扣资格。联机时只有约了那天早上的考生本人能考，其他人可以跟着旁观。
- **起跳、下落时施法**：战斗视角下，刚起跳那一刻或下落途中射出的术式，可能不会正好飞向准星。
- **关掉菜单后的提示**：魔术面板偶尔会提示先松开施法键，下一次按下就正常了。
- **偶发崩溃**：更早的测试中，一个仅用于旁观的客户端在测试工具切换窗口时崩溃过；之后未再复现，原因尚未查清。
- **早期版本的史诗战斗客户端配置（仅限 0.4.0 之前）**：在史诗战斗设置中点保存把 `first_person_model` 存成关闭的问题已在 0.4.0 修复；若此前旧版已存成关闭、日后卸掉本模组，只需到史诗战斗设置的模型页（Model）重新打开 First-person Model 并保存一次。
- **原版「默认」世界首次建档耗时**：不用「菲托亚领地」时，首次创建世界需要先搜寻村址，在配置较低或高负载环境下可能耗时较久（再次打开世界会跳过搜索）；没装模组时建的世界不会补出村子。
- **测试范围有限**：0.4.0 的联机在本机回环专用服加两个真实客户端上通过了私有对白、重连持久化与旧版拒连验证，更早版本测过最高 180 毫秒模拟延迟，尚未做实际异地公网联机或与其他地形模组的兼容测试。
- **存档**：0.4.0 已在专用服上验证公开 0.3.0 真实旧村存档副本的升级、保存与重开，玩家背包/装备、术式熟练度、课程进度、考试邀约、五位住户、书架与 30 只旧箱均完整保留。直接从 0.1.x 或 0.2.0 跨版本升级到 0.4.0 尚未实测。

## Building from source / 从源码构建

Java 21 is required.

```text
Windows:          .\gradlew.bat build
Linux and macOS:  bash ./gradlew build
```

The JAR is written to `build/libs/`. Epic Fight is fetched from Modrinth's Maven and GeckoLib from its own Maven
during the build; nothing has to be downloaded by hand.

需要 Java 21。Windows 上运行 `.\gradlew.bat build`，Linux 和 macOS 上运行 `bash ./gradlew build`。JAR 在 `build/libs/` 里。
构建时会自动从 Modrinth 的 Maven 取 Epic Fight、从 GeckoLib 自己的 Maven 取 GeckoLib，不用手动下载。

## License / 许可

- Code, data and build scripts: GNU GPL v3.0 or later — see `LICENSE`. The build scripts started from the NeoForged
  MDK template, whose MIT notice is kept in `TEMPLATE_LICENSE.txt`; the Gradle wrapper files (`gradlew`,
  `gradlew.bat`, `gradle/wrapper/`) stay under the Apache License 2.0.
- The mod's own art and writing: © 2026 Le9umess, all rights reserved — see `LICENSE-ASSETS`. Playing, videos,
  screenshots and modpacks that download the mod from its official pages are welcome.
- 代码、数据和构建脚本用 GPL 第 3 版或更新版本。构建脚本改自 NeoForged MDK 模板，它的 MIT 声明保留在
  `TEMPLATE_LICENSE.txt`；Gradle wrapper 的文件（`gradlew`、`gradlew.bat`、`gradle/wrapper/`）仍用 Apache License 2.0。
- 本模组自己的美术和文字版权归 Le9umess，保留所有权利。欢迎游玩、做视频、截图，也欢迎放进从官方页面下载本模组的整合包。
- Third-party files and dependencies: see `THIRD-PARTY.md`.

*Mushoku Tensei* and its characters belong to their respective rights holders. This project is not
affiliated with or endorsed by them, and it is not sold or monetised in any way.
《无职转生》及其人物归各自的权利人所有；本项目与权利人无关，也不以任何方式收费或盈利。

## How this mod is made / 制作方式

Made by Le9umess with AI assistance in development.
本模组由 Le9umess 制作，AI 辅助进行开发制作。

Source provenance / 源码来源：Le9umess · JR-0.1.0 — [source statement / 来源说明](SOURCE-PROVENANCE.md).

## Links / 链接

- Bug reports and suggestions / 问题反馈和建议: <https://github.com/le9umess/Jobless-Reincarnation-Unofficial-/issues>
- Player wiki / 玩家百科: <https://le9umess.com/mod-wiki/>
- QQ group / QQ催更群: 1131826877
