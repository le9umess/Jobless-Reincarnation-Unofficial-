# Jobless Reincarnation · 无职转生

**0.7.0 · 2026-12-29 · Minecraft Java 1.21.1 · NeoForge · Protocol / 协议 50**

[0.7.0 GitHub Release](https://github.com/le9umess/Jobless-Reincarnation-Unofficial-/releases/tag/v0.7.0) · [Player wiki / 玩家百科](https://le9umess.com/mod-wiki/) · [Installation / 安装](#install) · [中文介绍](#zh)

An unofficial, free fan mod that brings *Mushoku Tensei* to Minecraft (Java `1.21.1`, NeoForge). Grow up in Buena Village, learn magic from Roxy and the sword from Paul, tutor Eris in Fortress City Roa, and now set out across the Demon Continent.

After the sky omen over Roa, a blinding flash carries you and Eris away to the Demon Continent. From the first campfire on the wasteland, you and Eris travel with Ruijerd through Migurd Village to the pass overlooking Rikarisu. Along the way there are five new creatures, a Coyote Den to clear, nine new pieces of gear and five AI-generated music tracks.

《无职转生》的非官方免费同人模组，适用于 Minecraft Java `1.21.1` 和 NeoForge。在布耶纳村长大，跟洛琪希学魔术、跟保罗学剑，到罗亚给艾莉丝当家庭教师，再踏上魔大陆。

罗亚的天空出现异象之后，一道白光把你和艾莉丝带到了魔大陆。这一版从荒原上的第一堆火开始，和瑞杰路德同行，经过米格路德村，走到利卡里斯城外。路上有五种新生物、一座郊狼巢穴和九件新装备，还有五首 AI 生成的配乐。

<a id="install"></a>

## Requirements / 安装与升级

| Component | Required version | Install on |
| --- | --- | --- |
| Minecraft Java | `1.21.1` | Client and server |
| Java | `21` | Client and server |
| NeoForge | `21.1.251` or a later `21.1.x` | Client and server |
| [Epic Fight](https://www.curseforge.com/minecraft/mc-mods/epic-fight-mod) | **Exact `21.17.3.1`** | Client and server |
| [GeckoLib](https://www.curseforge.com/minecraft/mc-mods/geckolib) | `4.9.3` or a later `4.x` (tested with `4.9.3`) | Client and server |
| [Punchy!](https://www.curseforge.com/minecraft/mc-mods/punchy) | **`3.2a` or later** (tested with `3.2c`) | **Client only** |

**Updating a save?** Back it up first and test a copy. Update every client and the server together (protocol `44` → `50`). The new chapter needs a new world. `0.6.0` saves can be continued, but they do not gain the Demon Continent, and their Nether portals stay open. Saves from before `0.6.0` have not been tested one by one. For a downgrade, restore the original backup.

**Choosing a world?** Select **Jobless Reincarnation World** (called **Fittoa Region** up to `0.6.0`) under Create New World → World → World Type (dedicated server: `level-type=jobless_reincarnation:fittoa`). Outer seas and Nether portals unlock after Turning Point 1.

**Optional shaders:** Shaders are completely optional. Our tested setup is NeoForge `21.1.251`, Sodium `0.8.13`, and Iris `1.8.14-beta.1` with [Complementary Reimagined](https://modrinth.com/shader/complementary-reimagined). Sodium `0.8.15` requires NeoForge `21.1.262` or newer to launch. If you install Iris, rebind its "Toggle Shaders" (default `K`) and "Reload Shaders" (default `R`) keys in Controls so they do not trigger together with opening the Magic Journal or toggling Epic Fight mode.

| 组件 | 要求版本 | 安装位置 |
| --- | --- | --- |
| Minecraft Java | `1.21.1` | 客户端与服务端 |
| Java | `21` | 客户端与服务端 |
| NeoForge | `21.1.251` 或更新的 `21.1.x` | 客户端与服务端 |
| [史诗战斗（Epic Fight）](https://www.curseforge.com/minecraft/mc-mods/epic-fight-mod) | **必须精确为 `21.17.3.1`** | 客户端与服务端 |
| [GeckoLib](https://www.curseforge.com/minecraft/mc-mods/geckolib) | `4.9.3` 及以上 `4.x`（实测 `4.9.3`） | 客户端与服务端 |
| [Punchy!](https://www.curseforge.com/minecraft/mc-mods/punchy) | **`3.2a` 或更新**（实测 `3.2c`） | **仅客户端** |

**升级前请备份存档，先用副本验证。** 服务端和所有客户端须一起更新到 `0.7.0`（协议 `44` → `50`）。新章节要新建世界才能玩。`0.6.0` 的存档能接着玩，但不会多出魔大陆，也不会锁下界门；更早版本的存档没有逐个测过。需要回退时请恢复原备份。

**想去魔大陆？** 在「创建新的世界 → 世界 → 世界类型」选择**无职转生世界**（`0.6.0` 及以前叫「菲托亚领地」）；专服设 `level-type=jobless_reincarnation:fittoa`。远海和下界门要等走完转折点一才开放。

**可选光影：** 光影可装可不装。实测过的组合是 NeoForge `21.1.251`、Sodium `0.8.13`、Iris `1.8.14-beta.1` 配 [Complementary Reimagined](https://modrinth.com/shader/complementary-reimagined)。Sodium `0.8.15` 要 NeoForge `21.1.262` 以上才能启动。装了 Iris 的话，先到按键设置里把它的「启用/禁用光影」（默认 `K`）和「重新加载光影包」（默认 `R`）换个键，不然会和打开手札、Epic Fight 切换模式一起触发。

## On the Demon Continent · 0.7.0

- **Turning Point 1 and the first campfire.** Once the sky omen appears over Roa, sneak-right-click your Diary and follow the guide to the meadow outside the city to begin Turning Point 1. You wake up on the barren Demon Continent beside a campfire with Eris and Ruijerd.
- **Migurd Village to the pass outside Rikarisu.** Spend a night in Roxy's hometown and meet her parents, then cross the canyon, fight Stone Treants, make camp for the night, and climb to the pass outside Rikarisu. Entering the city comes in a later release.
- **Sea chart and island surveys.** Follow the sea chart in your Diary to find landmarks on each island; finding them all earns a keepsake. Examining both spiral wall panels at a ruin teaches two exploration tool recipes.
- **Wasteland creatures and gear.** Five new creatures, a Coyote Den to clear, and nine new pieces of gear. Demon Continent wood and stone can be worked just like vanilla materials.
- **Five AI-generated music tracks.** Dedicated tracks for Buena Village, Roa, the Demon Continent, formal sparring, and key battles—you can turn them off in the mod settings.

<details>
<summary>Earlier chapters · Buena Village and Fortress City Roa (0.1.0 – 0.6.0)</summary>

- **In Roa (0.6.0).**
  - **Five optional advanced lessons.** Each basic lesson unlocks its own follow-up: reading, arithmetic, magic, Sword God footwork, and non-lethal Practice Stance sparring with Eris.
  - **A day off in Roa & Eris's tenth birthday ball.** Finish all five basic lessons to visit the market and bookshop (*Notes on the Six Continents' Tongues* and *Eris's First Ledger*). Carry two Apprentice Wands to the tenth birthday ball, complete both dances (optional relaxed mode), and gift one wand each to Eris and Ghislaine.
  - **Two years later & Aqua Heartia.** Confirm in singleplayer, or have every online player gift both wands and vote in multiplayer, to advance to Two Years Later; the host or an operator can also force-advance. Eris grows to age twelve and gives you **Aqua Heartia** on your tenth birthday. Take it outside the city to test it and watch the omen in the sky.
  - **The West Gate & Human Tongue script.** Climb the South Tower and walk ~54 blocks along the west-wall rampart to the Southwest Corner Tower, and spot `M` on the front of the Stone Cannon Tome and `Liburu` on the Roa Bookshop exterior sign.
- **Fortress City Roa & the Fittoa Main Road (0.5.0).** North of Buena Village along the Fittoa Main Road lies **Fortress City Roa**—with Paul's farewell bout, the **Fittoa Carriage** with Ghislaine, Boreas Manor tutoring and five basic lessons, 22 city residents, **Roa Bookshop**, and two-way paid coaches for 5 Asura Copper Coins.
- **Buena Village, Magic & Swordplay (0.1.0 – 0.4.0).** Grow up in Buena Village with Paul, Zenith, Lilia, Roxy, and Sylphie; learn ten spells including Roxy's Graduation Exam and standalone Cumulonimbus; train battle aura and sword techniques with Paul; and track memories in your personal **Diary** and Magic Journal (`K`), with built-in Brass HUD and Punchy! first-person animations.

</details>

<a id="zh"></a>

## 踏上魔大陆 · 0.7.0

- **转折点一和第一堆火。** 罗亚天上出现异象以后，潜行右键日记，跟着指引走到城外的草地，就能开始转折点一。醒来已经在魔大陆的荒原上，火堆旁是艾莉丝和瑞杰路德。
- **米格路德村到利卡里斯山口。** 在洛琪希的故乡借宿一晚，见到她的父母，再穿过裂谷、打石魔木、扎营过夜，走到城外的山口。这一版还进不了城。
- **海图和探岛。** 照着日记里的海图找每座岛的地标，找齐有纪念品。在遗迹里看齐两块螺纹壁板，能学会两件探索工具的做法。
- **荒原的生物和装备。** 五种新生物，一场郊狼巢穴镇守战，九件新装备。魔大陆的木头和石头能像原版一样加工。
- **五首 AI 生成的配乐。** 布耶纳村、罗亚、魔大陆、正式对练和关键战斗各一首，可以在模组设置里关掉。

<details>
<summary>前情回顾 · 布耶纳村与要塞都市罗亚（0.1.0 – 0.6.0）</summary>

- **走进罗亚（0.6.0）。**
  - **五门选修课。** 每学完一门基础课，就能选修对应进阶课。读写、算术、魔术之外，还可以跟着基列奴和艾莉丝练剑神流步法，踩错时会有纠正提示。和艾莉丝进阶对练时，双方各有一条「练习体势」。任意一方降到一半就停手，不损失生命或装备耐久。
  - **罗亚的第一个休息日与艾莉丝十岁生日舞会。** 五门基础课全部结束后，跟着光柱去集市和书店，读《六大陆语言见闻手札》与《艾莉丝的第一张账单》。带两根初学者魔杖参加十岁生日舞会（可选宽松模式），散席后分别赠予艾莉丝和基列奴。
  - **两年后与傲慢水龙王。** 单人确认，或者联机时全员送齐两根魔杖后投票，就能推进到「两年后」；房主和管理员也可以强制推进。艾莉丝长到十二岁，在你的十岁生日把长杖「**傲慢水龙王**」交给你。带它去城外试杖，留意天上的异象。
  - **西门城墙与人间语。** 从南塔内侧登楼沿西墙步道走约 54 格到西南角楼；岩炮弹魔法书正面可见 `M` 小印，罗亚书店门外可见 `Liburu` 桦木牌。
- **要塞都市罗亚与菲托亚大道（0.5.0）。** 沿布耶纳西侧大道向北可达罗亚；包含保罗离别演练、与基列奴同乘的领地马车、伯雷亚斯宅受聘与五门基础课、22 位城内居民、罗亚书店与单程 5 铜付费马车。
- **布耶纳村、魔术与剑术（0.1.0 – 0.4.0）。** 格雷拉特家宅与全村居民、十种术式（含洛琪希亲授冰结领域与毕业考试解锁的豪雷积雨云）、保罗剑术对练与三派剑技、实体《日记》、魔术手札（`K`）、黄铜 HUD 资源包与 Punchy! 第一人称手部动作。

</details>

## Known limitations / 已知问题和限制

- **Rikarisu city gate.** Entering Rikarisu comes in a later release; digging and building inside the crater are disabled in survival mode for `0.7.0`.
- **Two choices per screen in the dialogue box.** Scroll with the mouse wheel or press `Up` / `Down` when a menu has more than two options.
- **Default world type.** Vanilla "Default" worlds never include Roa or the Demon Continent, and some seeds may not generate Buena Village.
- **Graduation exam disconnect.** Logging out partway through the graduation exam trip cancels that excursion; you can rebook it with Roxy.
- **Minor display and combat-view caveats.** The coachman's hat brim can clip slightly near the roof beam at certain angles. A long right page in the physical Diary can occasionally show a half line at the bottom scroll edge. In combat view, casting at the exact moment of jumping or falling may slightly miss the crosshair, and closing a menu can occasionally show a stray release-use prompt. In third person, Water Ball, Fire Ball and Stone Cannon leave from in front of the face instead of the wand tip.

- **利卡里斯城门暂未开放。** 进城留到以后的版本；`0.7.0` 里，生存模式下还不能在环形山内挖掘或建造。
- **交谈框单屏显示两项。** 菜单超过两项时用鼠标滚轮或 `↑` / `↓` 翻看其余选项。
- **默认世界类型。** 原版「默认」世界不含罗亚与魔大陆，有些种子也不会生成布耶纳村。
- **毕业考试途中下线。** 赴考途中下线会取消这一趟，重新登录后可以再向洛琪希约考。
- **其他已知细节。** 马车夫帽檐个别角度会微贴车厢横梁；实体日记长右页滚到底边偶露半行；战斗视角起跳或下落瞬间施法可能略有偏差；关菜单后偶发松开施法键提示；第三人称下，水弹、火球和岩炮弹从脸前飞出，不是从杖尖。

## Building from source / 从源码构建

Java 21 is required.

```text
Windows:          .\gradlew.bat build
Linux and macOS:  bash ./gradlew build
```

The JAR is written to `build/libs/`. Epic Fight is fetched from Modrinth's Maven and GeckoLib from its own Maven during the build; nothing has to be downloaded by hand.

需要 Java 21。Windows 上运行 `.\gradlew.bat build`，Linux 和 macOS 上运行 `bash ./gradlew build`。JAR 在 `build/libs/` 里。构建时会自动从 Modrinth 的 Maven 取 Epic Fight、从 GeckoLib 自己的 Maven 取 GeckoLib，不用手动下载。

## License / 许可

- Code, data and build scripts: GNU GPL v3.0 or later — see `LICENSE`. The build scripts started from the NeoForged MDK template, whose MIT notice is kept in `TEMPLATE_LICENSE.txt`; the Gradle wrapper files (`gradlew`, `gradlew.bat`, `gradle/wrapper/`) stay under the Apache License 2.0.
- The mod's own art and writing (excluding the five AI-generated music tracks below): © 2026 Le9umess, all rights reserved — see `LICENSE-ASSETS`. Other art and writing in this mod also make extensive use of AI tools under Le9umess's direction. Playing, videos, screenshots and modpacks that download the mod from its official pages are welcome.
- Background music (AI-generated): the five instrumental tracks under `sounds/music/` (`buena_village.ogg`, `roa_city.ogg`, `demon_continent.ogg`, `sparring_duel.ogg`, `battle.ogg`) were generated from text descriptions with **Google Flow Music (Lyria)** without uploading or sampling anime or third-party audio, selected by the author, loudness-normalized, loop-edited (`sparring_duel.ogg` and `battle.ogg`), and converted to OGG. See `MUSIC-SOURCES.md` and `LICENSE-ASSETS` for source hashes, processing notes, and terms.
- 代码、数据和构建脚本用 GPL 第 3 版或更新版本。构建脚本改自 NeoForged MDK 模板（MIT 声明见 `TEMPLATE_LICENSE.txt`）；Gradle wrapper（`gradlew`、`gradlew.bat`、`gradle/wrapper/`）用 Apache License 2.0。
- 本模组自己的美术和文字（不含下文五首 AI 生成配乐）版权归 Le9umess，保留所有权利（见 `LICENSE-ASSETS`）。本模组其余美术和文字也大量使用 AI 工具制作，由 Le9umess 主导。欢迎游玩、做视频、截图，也欢迎放进从官方页面下载本模组的整合包。
- 背景配乐（AI 生成）：`sounds/music/` 下的五首纯器乐（`buena_village.ogg`、`roa_city.ogg`、`demon_continent.ogg`、`sparring_duel.ogg`、`battle.ogg`）由 **Google Flow Music（Lyria 模型）** 按文字描述生成（未上传或采样动画原声或任何第三方音频），经作者挑选、调校响度、为对练曲和战斗曲剪循环并转为 OGG；原始 WAV 母版校验、处理步骤与使用声明见 `MUSIC-SOURCES.md` 与 `LICENSE-ASSETS`。
- Third-party files and dependencies: see `THIRD-PARTY.md`.

*Mushoku Tensei and its characters belong to their respective rights holders. This is an unofficial fan work. It is not affiliated with or endorsed by the rights holders of Mushoku Tensei. It uses no official artwork or soundtrack audio, and the mod itself is completely free and contains no paid content.*

*《无职转生》及其人物归各自的权利人所有。这是非官方同人作品，与《无职转生》权利人无关，亦未获其认可。不使用任何官方美术图或官方原声音频，模组本身完全免费，不含任何付费内容。*

## Credits / 致谢

- Human Tongue decorative pixel glyphs (`M` on the Stone Cannon Tome cover, `Liburu` on the Roa Bookshop exterior sign) are custom-drawn for this mod based on the anime Season 1 visual adaptation and the community decipherment documented by **LemonSodaA (u/LemonSoda2021)**.
- 岩炮弹魔法书正面封面（`M`）与罗亚书店门外招牌（`Liburu`）使用的人间语装饰像素字形，由本模组参考动画第一季视觉设定及社区破译者 **LemonSodaA (u/LemonSoda2021)** 的对照资料重新绘制。

## How this mod is made / 制作方式

Made by Le9umess with AI assistance in development. The five background music tracks are AI-generated.
本模组由 Le9umess 制作，AI 辅助进行开发制作。五首配乐由 AI 生成。

Source provenance / 源码来源：Le9umess · JR-0.1.0 — [source statement / 来源说明](SOURCE-PROVENANCE.md).

## Links / 链接

- [GitHub Releases](https://github.com/le9umess/Jobless-Reincarnation-Unofficial-/releases)
- [CurseForge](https://www.curseforge.com/minecraft/mc-mods/jobless-reincarnation-unofficial)
- Bug reports and suggestions / 问题反馈和建议: <https://github.com/le9umess/Jobless-Reincarnation-Unofficial-/issues>
- Player wiki / 玩家百科: <https://le9umess.com/mod-wiki/>
- QQ group / QQ催更群: 1131826877
