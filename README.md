# Jobless Reincarnation · 无职转生

**0.6.0 · 2026-12-17 · Minecraft Java 1.21.1 · NeoForge · Protocol / 协议 44**

[0.6.0 GitHub Release](https://github.com/le9umess/Jobless-Reincarnation-Unofficial-/releases/tag/v0.6.0) · [Player wiki / 玩家百科](https://le9umess.com/mod-wiki/) · [Installation / 安装](#install) · [中文介绍](#zh)

An unofficial, free fan mod that brings the childhood and Fortress City Roa tutoring chapters of *Mushoku Tensei* to Minecraft (Java `1.21.1`, NeoForge). Grow up in Buena Village, learn magic from Roxy and the sword from Paul, meet Sylphie under the big tree, and journey along the Fittoa Main Road to Fortress City Roa—tutoring Eris and training with Ghislaine across two years through advanced lessons, Roa's first day off, Eris's tenth birthday ball, **Aqua Heartia**, and the violet-brown sky omen over Roa.

非官方免费同人模组，在 Minecraft（Java `1.21.1` / NeoForge）中重现《无职转生》幼年篇与要塞都市罗亚家庭教师篇。在布耶纳村长大，向洛琪希学魔术、向保罗学剑、在大树下结识希露菲，随后沿菲托亚大道前往要塞都市罗亚，与艾莉丝和基列奴度过两年教习与练剑时光——涵盖五门进阶课、罗亚第一个休息日、艾莉丝十岁生日舞会、步入「两年后」、获赠菲利普与绍罗斯向宫廷名匠定制的长杖「**傲慢水龙王**」，以及罗亚上空骤现的紫褐天穹前兆。

<a id="install"></a>

## Requirements / 安装与升级

| Component | Required version | Install on |
| --- | --- | --- |
| Minecraft Java | `1.21.1` | Client and server |
| Java | `21` | Client and server |
| NeoForge | `21.1.251` or a later `21.1.x` | Client and server |
| [Epic Fight](https://www.curseforge.com/minecraft/mc-mods/epic-fight-mod) | **Exact `21.17.3.1`** | Client and server |
| [GeckoLib](https://www.curseforge.com/minecraft/mc-mods/geckolib) | `4.9.3` or a later `4.x` (tested with `4.9.3`) | Client and server |
| [Punchy!](https://www.curseforge.com/minecraft/mc-mods/punchy) | **`3.2a` or later** (tested with `3.2a`) | **Client only** |

**Updating a save?** Back it up first and test a copy. Update every client and the server together (protocol `42` → `44`). Install **Punchy! `3.2a` or newer on each client**. Version `3.0` ignores Aqua Heartia’s first-person animation rule. For a downgrade, restore the original backup.

**Choosing a world?** Select **Fittoa Region** under Create New World → World → World Type. For a new dedicated server world, set `level-type=jobless_reincarnation:fittoa`. Only new Fittoa worlds created from `0.6.0` get the expanded West Gate and the new bookshop sign. Eligible `0.5.0` Fittoa saves keep the original city, containers and lesson progress and can continue the story. Default worlds and earlier saves without Roa do not gain a city.

| 组件 | 要求版本 | 安装位置 |
| --- | --- | --- |
| Minecraft Java | `1.21.1` | 客户端与服务端 |
| Java | `21` | 客户端与服务端 |
| NeoForge | `21.1.251` 及以上 `21.1.x` | 客户端与服务端 |
| [史诗战斗（Epic Fight）](https://www.curseforge.com/minecraft/mc-mods/epic-fight-mod) | **必须精确为 `21.17.3.1`** | 客户端与服务端 |
| [GeckoLib](https://www.curseforge.com/minecraft/mc-mods/geckolib) | `4.9.3` 及以上 `4.x`（实测 `4.9.3`） | 客户端与服务端 |
| [Punchy!](https://www.curseforge.com/minecraft/mc-mods/punchy) | **`3.2a` 或更新**（实测 `3.2a`） | **仅客户端** |

**升级前请备份存档，先用副本验证。** 服务端和所有客户端须一起更新到 `0.6.0`（协议 `42` → `44`）。每位玩家都要把客户端的 **Punchy! 升至 `3.2a` 或以上**。旧版 `3.0` 会忽略「傲慢水龙王」的第一人称动作规则。需要回退时请恢复原备份。

**想从新西门登墙？** 在「创建新的世界 → 世界 → 世界类型」选择**菲托亚领地**。专服新建世界时设 `level-type=jobless_reincarnation:fittoa`。从 `0.6.0` 起新建的菲托亚世界才有扩建的西城墙和新书店招牌。已有罗亚资格的 `0.5.0` 菲托亚旧档可续玩剧情，原城、存物和课程记录都保留。原版「默认」世界和原先不带城的旧档不会补建罗亚。

## In Roa · 0.6.0

- **Five optional advanced lessons.** Each basic lesson unlocks its own follow-up. Practice reading, arithmetic, magic and Sword God footwork, or spar with Eris. Watch Ghislaine and Eris demonstrate the steps. Advanced sparring stops when either Practice Stance bar reaches half. You lose neither health nor gear durability.
- **A day off in Roa.** Finish all five basic lessons to visit the market and bookshop. Follow your private guide beam, read *Notes on the Six Continents’ Tongues* and revisit *Eris’s First Ledger* at the shop after the outing.
- **Eris’s tenth birthday ball.** Carry two Apprentice Wands before accepting. Learn both dances at your own pace with optional relaxed mode, then give one wand each to Eris and Ghislaine.
- **The West Gate.** Climb the South Tower and walk about 54 blocks along the new rampart to the Southwest Corner Tower. Look for red-and-gold banners, lamps and a lookout above the gate. Companions wait in the street and rejoin when you return. The open arch still lets hostile mobs through at night.
- **Script and dialogue.** Look for `M` on the front of the Stone Cannon Tome and `Liburu` above the localized name on the Roa Bookshop sign. Narration hides portraits, item and action cues clear the dialogue box, and short gold prompts guide courtyard drills.

<details>
<summary>Story spoilers · Two years later and Aqua Heartia</summary>

In singleplayer, confirm the time skip after giving both wands. In multiplayer, normally everyone online must have given both gifts and vote yes. Once at least one online player has given both, the host or an online level 2+ operator can override the vote. Confirm in-game, including after using `/jr_roa advance`.

Eris grows to age twelve. The world clock stays unchanged. Players keep their progress and can revisit lessons, but missed events do not replay. On your own tenth birthday, Eris presents **Aqua Heartia**, a staff commissioned by Philip and Sauros. Take it outside the city and watch the sky over Roa.

</details>

<details>
<summary>Earlier chapters · Buena Village, the journey and the first lessons in Roa</summary>

- **New in 0.5.0.**
  - **Fortress City Roa & the Fittoa Main Road.** In new **`Fittoa Region`** Overworld saves created in `0.5.0+` (whether vanilla Generate Structures is on or off; dedicated server `level-type=jobless_reincarnation:fittoa`), you spawn on the road south of Buena Village, roughly 250–270 blocks from the village centre. Leaving Buena Village's western junction along the Fittoa Main Road leads north to **Fortress City Roa**, complete with twin-towered West Gate, coach shelter, Gear Street, residential lanes, Commercial Plaza, Roa Bookshop, Boreas Manor, and tiered city container loot. Existing `0.4.0` saves and new vanilla "Default" worlds keep working as before without adding Roa retroactively.
  - **Paul's farewell & escort carriage.** After finishing Paul's first sword lesson and **winning his two-phase sparring match** in a `0.5.0+` Fittoa Region world, speak to Paul empty-handed and choose **Let’s hear it → I’m ready** to start the farewell bout (Earth Wall and Cumulonimbus are disabled; non-lethal and non-destructive). Wake aboard the custom **Fittoa Carriage** across from **Ghislaine**, read **Paul's Letter**, and either enjoy the scenery or nap ahead to Roa's West Gate before riding through town to the Boreas gate. Interrupted escorts resume cleanly (at the West Gate shelter after reading the letter and reaching Roa, or with Paul before that stage).
  - **Boreas Manor hiring & five lessons.** Visit Roa to earn **Arriving at the Citadel**. Check in with the gatekeeper and follow Ghislaine to the classroom. Speak to **Eris**, cast a spell such as Water Ball with your **Apprentice Wand** in view of both characters, then speak to Eris again to earn **Tutor to House Boreas**. Teach reading, arithmetic or basic magic. Scroll down to **Train in the yard** and bring a **Practice Wooden Sword**. Ghislaine keeps hers drawn for Sword God footwork. In sparring, Eris keeps hers drawn and swings back after the first valid contact. Each puts it away when her drill ends. Select a completed lesson and choose **Review basic lesson**. After completing the advanced lesson, you can also choose **Review advanced lesson**.
  - **22 city residents, Roa Bookshop & paid coaches.** Chat with 22 district residents in Roa; trade Asura coins (with automatic change) at **Roa Bookshop** on the Commercial Plaza for three readable books (*Human Tongue Primer*, *Fittoa Merchant Arithmetic*, *Regional Travel Notes*), paper, and ink sacs (the locked 7-gold *Plant Dictionary* is display-only); and ride two-way public coaches between Buena's west sign and Roa's West Gate shelter for **5 Asura Copper Coins one way** (with an optional skip aboard) once you have visited Roa.
  - **Expanded Diary & stage-aware hints.** Adds four Roa memory pages (*Setting Out*, *The Citadel of Roa*, *Tutor to House Boreas*, *First Lessons in Roa*) and stage-aware next-step hints on reload (with existing graduation-exam hints taking priority).
- **Buena Village & Fittoa Region.** In **"Fittoa Region"** worlds (spawning on the road south of Buena Village, roughly 250–270 blocks from the village centre) or standard worlds where a suitable site is found, one Buena Village is built into the terrain: the Greyrat home with Paul's sparring ground beside its yard, the well plaza, a watermill on the stream, fields, cottages, **Rawls' cabin** by the forest, and a watchtower—populated in `0.4.0+` worlds with ambient townsfolk, 87 tiered village containers, and 2 dedicated Greyrat House chests (**Paul's Gift Sword**, Practice Wooden Sword, Apprentice Wand, Greyrat Map Scroll, and *Roxy's Lesson Notes*).
- **Named characters & dialogue boxes.** Paul, Zenith, Lilia, and Roxy live in the Greyrat home, Sylphie waits under the big tree on the hill, and Eris & Ghislaine reside at Boreas Manor in Roa—each with custom models, Epic Fight animations, and bottom-of-screen dialogue boxes.
- **What should they call you?** On first join, choose how the family addresses you (Rudy, your game name, or a custom name up to 16 characters), changeable anytime in the Magic Journal (`K`), and receive a personal **Diary** synced with the journal's Diary tab.
- **Magic with Roxy & Graduation Exam.** Ten spells in total: eight learned from crafted tomes (Water Ball, Water Shield, Earth Wall, Air Burst, Healing, Fire Ball, Mire, Stone Cannon), Icicle Field taught in person by Roxy, and Saint-tier water magic Cumulonimbus unlocked via Roxy's Graduation Exam outside Buena Village (awarding the Migurd Amulet) and castable outside the exam site. Water Ball, Fire Ball, and Stone Cannon evolve through three forms as you practice.
- **The sword with Paul & Sparring.** Train with a Practice Wooden Sword to awaken battle aura, learn the first technique of three schools—Arm Strike (Sword God), Flow (Water God), and Tear Pouch (North God)—plus Longsword of Light, and challenge Paul in a two-phase ring bout.
- **Also:** the Mana Reader, practice dummy, Greyrat bookshelf guides, an over-the-shoulder combat view in Epic Fight's combat mode (configurable), a built-in brass hotbar/HUD resource pack (on by default), and first-person arm animations through Punchy!.

</details>

<a id="zh"></a>

## 走进罗亚 · 0.6.0

- **五门选修课。** 每学完一门基础课，就能选修对应进阶课。读写、算术、魔术之外，还可以跟着基列奴和艾莉丝练剑神流步法，踩错时会有纠正提示。和艾莉丝进阶对练时，双方各有一条「练习体势」。任意一方降到一半就停手，不损失生命或装备耐久。
- **罗亚的第一个休息日。** 五门基础课全部结束后，跟着只有自己看得见的光柱去集市和书店。店里能读《六大陆语言见闻手札》，完成这次出游后还能回去重读《艾莉丝的第一张账单》。
- **艾莉丝十岁生日舞会。** 接受邀请前，先在背包里备好两根初学者魔杖。两支舞都可选宽松模式，散席后把魔杖分别送给艾莉丝和基列奴。
- **西门与城墙。** 从南塔内侧登楼，沿约 54 格的步道走到西南角楼，途中可见红金旗帜、城墙灯火与门楼望台。同伴会在街上等你，下楼回到街面后重聚。夜间城外的怪物仍可能从敞开的门洞追进城。
- **人间语和对话。** 在岩炮弹魔法书正面找找 `M` 小印，在罗亚书店门外的桦木牌上能看到 `Liburu` 和本地语言店名。纯旁白页会收起头像和名牌，动作提示与物品名会避开对话栏，中庭演练时有金字提示。

<details>
<summary>后续剧情剧透 · 两年后与傲慢水龙王</summary>

单人赠完两杖后确认推进。普通联机要等每位在线玩家都赠齐两杖，再由全员投票同意。只要至少有一名在线玩家已赠齐，房主或权限等级 ≥2 的在线管理员也可以强制推进。可以通过对话发起，或输入 `/jr_roa advance`，两种方式都要在游戏内确认。

推进后艾莉丝长到十二岁，世界时钟不变。落后的玩家保留已有进度，课程可以补学，错过的活动不会补演。等到你的十岁生辰，艾莉丝会把菲利普与绍罗斯向宫廷名匠定制的长杖「**傲慢水龙王**」交到你手上。带它去城外试杖，留意罗亚上空的紫褐色天象。

</details>

<details>
<summary>前情回顾 · 布耶纳村、马车与罗亚的第一堂课</summary>

- **0.5.0 新增内容**
  - **要塞都市罗亚与菲托亚大道**：在 `0.5.0` 起新建的**「菲托亚领地」**主世界中（原版「生成结构」开、关均生效；专服设 `level-type=jobless_reincarnation:fittoa`），玩家出生在布耶纳村南边的路上，离村中心约 250–270 格。从布耶纳西侧路口沿菲托亚大道向北可抵达**要塞都市罗亚**，内含双塔西门与候车处、器具街、民居巷与南街、商业广场（罗亚书店与装订作坊）、伯雷亚斯领主宅邸及城内分档容器奖励。既有 `0.4.0` 旧档与新建「默认」世界保持原样，不补建罗亚。
  - **离别与护送马车**：在 `0.5.0+` 菲托亚领地世界赢下保罗两阶段对练后，空手右键保罗，选「听听看」和「准备好了」开启离别演练（禁土壁与豪雷积雨云，不致死、不掉物、不破地形）；醒来在独立建模的**领地马车**里向剑王**基列奴**念完并收下《保罗的信》，读完可继续看风景或打盹跳至罗亚西门外再驶入宅门。中断后可按阶段续乘（已读信并到城后的中断找西门候车棚售票人续完最后一程；未到该阶段的中断回村找保罗重新确认）。
  - **伯雷亚斯宅受聘与五门课**　首次到访罗亚可解锁「初抵要塞都市」。向宅门守卫报到，跟基列奴进教室见**艾莉丝**。交谈后，在两人都看得见的地方拿**初学者魔杖**成功施放一次已学魔术，例如水弹术。再找艾莉丝确认受聘，解锁「伯雷亚斯家的家庭教师」。教室里可以教读写、算术和初级魔术。往下翻到「去中庭练剑」，带上**练习木剑**。步法课由基列奴全程持剑示范，对练时艾莉丝全程持剑，第一次有效接触后会挥剑反击。结束练习时收剑。五门课按玩家独立记录，选中已学课程后，点击「复习基础课」。完成对应进阶课后，也可选「复习进阶课」。
  - **22 位城内居民、罗亚书店与付费往返马车**：城内 22 位居民均可对话问路闲聊；商业广场北侧**罗亚书店**支持用阿斯拉钱币（自动找零）购入三本敞架可读成书（《人类语初阶识字帖》《菲托亚行商算术手抄本》《领地风物与旅途见闻录》）及纸墨补给（上锁七金币《植物辞典》暂不零售）；首次到访罗亚后开放**单程 5 枚阿斯拉铜币**的付费马车往返两地，支持车上跳过与断线续乘。
  - **日记新页与读档指引**：新增 4 页罗亚回忆，并按当前剧情阶段（含读档后）给出下一步指引（既有约考指引优先）。
- **布耶纳村与菲托亚领地**：在「菲托亚领地」世界（出生在村南路上，离村中心约 250–270 格）或默认世界找到合适村址时生成布耶纳村，含格雷拉特家宅与练剑空地、水井广场、水车坊、田地、民居、**罗尔兹家的小屋**与瞭望塔；`0.4.0+` 新建村庄带普通居民、87 处三档随机容器与家宅 2 只专属箱（保罗送的真剑、练习木剑、初学者魔杖、家藏大陆简图与《洛琪希的讲义》）。
- **剧情人物与交谈框**：保罗、塞妮丝、莉莉雅、洛琪希、希露菲以及罗亚的艾莉丝、基列奴均配备独立模型、史诗战斗动作与底部交谈框。
- **怎么称呼你与日记**：首次进入世界可选称呼（鲁迪、游戏名或自定义，最多 16 字），并自动获赠与魔术手札「日记」标签同步的实体《日记》。
- **魔术、毕业考试与剑术**：共十种术式（八本可合成魔法书、洛琪希亲授冰结领域、毕业考试解锁且可在考场外施放的水圣级魔术豪雷积雨云）；跟保罗练剑觉醒斗气，学三派入门剑技与光之太刀并进行两阶段对练。
- **另外**：测魔晶、练剑木人桩、家宅六本藏书导读、可开关的肩后战斗视角、默认启用的黄铜下方 HUD 资源包，以及 Punchy! 第一人称手部动作。

</details>

## Known limitations / 已知问题和限制

In a two-client walk, the 117 route samples had block light levels 4–12. The west-wall area still has darker spots. A short night check on Normal cannot guarantee a safe gate or city. The 94 city containers were preserved.

- **Two choices per screen in the dialogue box.** When a menu has three or four options (such as the Boreas lesson menu or Roa Bookshop catalog), scroll with the mouse wheel or press `Up` / `Down` to view the remaining choices.
- **Coachman hat brim.** At certain viewing angles the coachman's hat brim can clip slightly near the carriage roof beam; travel and skipping work normally.
- **Physical Diary right-page scroll.** When a long right-hand page scrolls in the physical Diary, the bottom edge of the viewport can occasionally show a half line of text without affecting reading.
- **Default world type vs. "Fittoa Region".** New worlds still default to vanilla "Default". For Buena Village on the Fittoa meadows plus Fortress City Roa, choose **`Fittoa Region`** under "Create New World -> World -> World Type". Vanilla "Default" worlds never include Roa and some seeds may not generate Buena Village or may return early from a graduation excursion.
- **Earlier gameplay & client caveats.** Logging out mid-graduation trip cancels that trip (rebookable without penalty); in combat view, casting at the exact instant of jumping or falling may slightly miss the crosshair; the magic panel occasionally shows a stray release-use prompt after closing a menu; an unconfirmed spectator-only crash occurred once in earlier testing when a test tool switched windows.

双端实走测得沿路 117 个采样点的方块光为 4–12 级，西墙仍有更暗的位置。普通难度下的短时夜间观察不能保证门洞或全城安全。城内原有 94 处箱桶均保留。

- **交谈框单屏显示两项**：遇到三到四个选项的菜单（如伯雷亚斯五门课或罗亚书店敞架书目）时，用鼠标滚轮或 `↑` / `↓` 方向键下翻即可看到其余选项。
- **马车夫帽檐**：个别角度下车夫帽檐会轻微贴近车厢横梁，不影响乘车与跳过功能。
- **实体日记右页滚动底边**：翻开实体日记且右页正文较长需要滚动时，可视区最底边偶尔会露出半行字，不影响上下滚动阅读。
- **默认世界类型与「菲托亚领地」**：新建世界默认仍是原版「默认」。想要稳定在布耶纳村南边路上开局并体验要塞都市罗亚，请在「创建新的世界 → 世界 → 世界类型」选择**「菲托亚领地」**；默认世界不含罗亚，部分种子也可能无村或毕业考提前返村。
- **其他已知边界**：毕业考赴考途中下线会取消当趟出行（可重约）；战斗视角下起跳或下落瞬间施法可能略有偏差；关菜单后偶发松开施法键提示；更早测试中一台仅旁观客户端切窗口时出现过一次原因待查的偶发崩溃。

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

*Mushoku Tensei and its characters belong to their respective rights holders. This is an unofficial fan work. It is not affiliated with or endorsed by the rights holders of Mushoku Tensei. It uses no official artwork, and the mod itself is completely free and contains no paid content.*

*《无职转生》及其人物归各自的权利人所有。这是非官方同人作品，与《无职转生》权利人无关，亦未获其认可。不使用任何官方美术图，模组本身完全免费，不含任何付费内容。*

## Credits / 致谢

- Human Tongue decorative pixel glyphs (`M` on the Stone Cannon Tome cover, `Liburu` on the Roa Bookshop exterior sign) are custom-drawn for this mod based on the anime Season 1 visual adaptation and the community decipherment documented by **LemonSodaA (u/LemonSoda2021)**.
- 岩炮弹魔法书正面封面（`M`）与罗亚书店门外招牌（`Liburu`）使用的人间语装饰像素字形，由本模组参考动画第一季视觉设定及社区破译者 **LemonSodaA (u/LemonSoda2021)** 的对照资料重新绘制。

## How this mod is made / 制作方式

Made by Le9umess with AI assistance in development.
本模组由 Le9umess 制作，AI 辅助进行开发制作。

Source provenance / 源码来源：Le9umess · JR-0.1.0 — [source statement / 来源说明](SOURCE-PROVENANCE.md).

## Links / 链接

- [GitHub Releases](https://github.com/le9umess/Jobless-Reincarnation-Unofficial-/releases)
- [CurseForge](https://www.curseforge.com/minecraft/mc-mods/jobless-reincarnation-unofficial)
- Bug reports and suggestions / 问题反馈和建议: <https://github.com/le9umess/Jobless-Reincarnation-Unofficial-/issues>
- Player wiki / 玩家百科: <https://le9umess.com/mod-wiki/>
- QQ group / QQ催更群: 1131826877
