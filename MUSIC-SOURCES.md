# 0.7.0 配乐来源与文件校验 / Music sources and file checks

五首器乐均由作者从 Google Flow Music（Lyria）按文字描述生成的作品中选定。下表将原始 WAV 与游戏中的 OGG 一一对应。文件名相对于 [配乐目录](src/main/resources/assets/jobless_reincarnation/sounds/music/)。使用说明见 [素材许可](LICENSE-ASSETS)。

The author selected five instrumental tracks generated from text prompts with Google Flow Music (Lyria). The tables match the original WAV masters with the OGG files under the [music directory](src/main/resources/assets/jobless_reincarnation/sounds/music/). See the [asset license](LICENSE-ASSETS) for terms of use.

## 原始母版 / Original WAV masters

| 场景 / Region or activity | 曲名 / Source title | WAV SHA-256 |
| --- | --- | --- |
| 布耶纳 / Buena | Pastoral Dawn | `30718b0e664de22bfc8525d80e6f12e28f4bf58b78975bdacbd2f6ef63e6440a` |
| 罗亚 / Roa | Fortress Dawn | `3c727342cfdabe783fa57b92f10304c20a1464c406bca7f6d3b7fbd2a02d9696` |
| 魔大陆 / Demon Continent | Red Earth | `66546ecc7d3b28154fe8568c005cfa2af895ec5e8dea422e20e312a2f3e50a5f` |
| 对练 / Sparring | Bladework | `99b0a98e470711225c8e6de0c60ceda161895e2e08b86f3d6227094324343ec5` |
| 战斗 / Battle | Ambush | `66389ee07205b548af79a93a6daa50625283505120b5097065847c16bedb256a` |

## 游戏文件 / In-game OGG files

| 游戏内曲名 / Track title | 文件 / File | OGG SHA-256 |
| --- | --- | --- |
| Buena Village (Daytime) | `buena_village.ogg` | `10c6e967b294c94c247775896cde4e4dd23365cfaa36833a606e1a9dd5cef2b9` |
| Fortress City Roa | `roa_city.ogg` | `a6aa7d996eff9221bd7f8bf9283b17e1682d9382a0702e580572891c25053c8c` |
| Demon Continent | `demon_continent.ogg` | `09bcb056cf10a21627e11122f1046117285ce1fddeb9c073f3ca48141e6edeba` |
| Sparring Duel | `sparring_duel.ogg` | `8d92969da264fbaad9b24a20445156e84f6fe7229065c93c8726bf990446dca2` |
| Battle (Ambush) | `battle.ogg` | `a7cf0abee174f83c89701f11578a0e219b4164b8f03834eba98295662856f481` |

## 处理步骤 / Processing

1. 五首均用 FFmpeg 分两遍测量和调整响度，目标为 −18 LUFS-I、−1.5 dBTP，LRA 设为 11。处理后的音频为 48 kHz 双声道。
2. 布耶纳、罗亚、魔大陆沿用各自完整曲长。对练曲取校准后第 819,200 帧至第 4,632,102 帧（从零计，不含末帧），用 12,000 帧（250 毫秒）的等功率交叉淡化形成循环接缝。
3. 战斗曲取校准后的第 0 帧至第 3,424,848 帧（从零计，不含末帧），循环长 71.351 秒。首尾使用短淡化处理，循环体单独校准至 −18 LUFS-I。
4. 用 libvorbis（质量 4）编码为 Ogg Vorbis，写入曲名与 AI 来源说明。两张表的 SHA-256 分别针对完整文件。原始 WAV 与来源凭证单独保管，转码后的 OGG 不用作原件签章证明。

1. FFmpeg measured and normalized each track in two passes, targeting −18 LUFS-I and −1.5 dBTP with LRA set to 11. The output was 48 kHz stereo.
2. The three regional tracks retained their full length. The sparring loop uses normalized sample frames 819,200 through 4,632,101 inclusive, counting from zero, with a 12,000-frame (250 ms) equal-power crossfade at the seam.
3. The battle loop spans normalized frames 0 through 3,424,847 inclusive, counting from zero. It lasts 71.351 seconds. Brief fades smooth the loop edges. The loop was independently levelled to −18 LUFS-I.
4. The tracks were encoded to Ogg Vorbis with libvorbis at quality 4 and tagged with their titles and AI origin. Each SHA-256 digest covers a complete file. The original WAV masters and provenance records are held separately. The converted files do not serve as proof of a signature on the originals.
