<p align="center">
  <img src="logo.png" width="160" alt="Holy Light & Shards Logo" />
</p>

# 圣光与碎片 · Holy Light & Shards

**Minecraft 1.20.1 Forge** · Mod ID: `focus` · Author: **LQ丶 (`lq.wylqpd`)** · License: **MIT**

一款专注于精致自定义 **3D 渲染法术特效**（零原版粒子、全 Iris / Oculus 光影兼容）的魔法模组，内置两大原创法术 **「圣光降临」** 与 **「记忆碎片」**，并提供可选的 **法器（Spellcasting Focus）** 物品。支持**独立运行**，也可作为 **Electroblob's Wizardry Redux（巫术学重制版）** 的纯净法术附属模组使用，并原生提供 **Yes Steve Model (YSM) 3.0** Molang 裸手施法查询接口。

---

## 核心特性 / Key Features

### 1. 圣光降临 (`focus:holy_light`)
- **自由无吸附地面预瞄**：长按右键持续蓄力，地面实时生成双层逆旋神圣法阵与 190 格贯天导引光束，严格跟随准星连续落点（无实体/方块中心吸附）。
- **智能空间落点**：
  - **纯水平 2D 距离限制（30 格，不计 Y 轴高度）**：即使身处高空 100+ 格俯瞰，依然平滑可控；
  - **穿透薄墙（≤ 4 格）**：可隔着室内外墙面精准落点；
  - **仰视底面自动锁定上表面**：站在悬空平台、廊桥或屋檐下方仰视底面时，自动锁定该平台正上方的暴露表面；
  - **悬崖陡壁防回跳**：面对深厚实心山体/悬崖时稳定锚定崖底，上下移动镜头全程单调连贯、绝不跳回远处。
- **贯天 3D 体积光柱**：松手释放 210 格高多层菲涅尔柔光柱、圣殿光束、螺旋光带、4 层浮空天使光环与 64 颗星钻微粒（全程采用光影安全 `RenderType`，在 Iris / Oculus + VanillaPlus 等光影下泛光自然、无黑块或裁切）。
- **超高柱形伤害与清理**：对目标上方 `180+` 格高度范围内生物造成 `12` 点无击退魔法伤害（可命中空中飞行目标），并自动清除半径 3 格内可被水流冲毁的脆弱杂物（草、花、火把、红石、铁轨、地毯、蛛网、薄雪等），严格保护箱子、门、灯笼、楼梯与实体建筑方块。

### 2. 记忆碎片 (`focus:glass_shard`)
- **长按持续引导，松手即停**：极低蓝耗（法器仅 `1 MP / 发`、无冷却条闪烁），在玩家周身无遮挡处持续凝结 4 种形态的 **3D 棱面水晶玻璃碎片**（灵感源自音游结晶碎片视觉美学），附带平滑发光丝带尾迹与 3D 晶体碎裂动画。
- **平滑准星导引（防绕圈防乱飞）**：飞行中以球面插值平滑追踪准星指向的实体或方块；瞄准空域时自动沿视线前方动态牵引，并在目标甩至后方或过冲时平滑释锁，杜绝空中乱飞与死循环绕圈。
- **完整箭矢级交互**：可打碎/引爆 **末地水晶**、追踪并伤害 **末影龙** 及多部件 Boss、激活 **标靶方块 / 钟 / 紫颂花 / 木质按钮 / 木质与测重压力板 / 绊线**（严格不触发石质压力板）、穿过火焰/岩浆后引燃 **TNT / 营火 / 蜡烛**，并可反弹 **恶魂火球**、摧毁潜影弹与盔甲架/展示框。

### 3. 法器 (`focus:focus`) 与纯净法术附属开关
- **独立模式**（未安装巫术学）：完整内置与巫术学一致的左下角法术 HUD（含独立蓝宝石法力条 + 冷却条 + 准星蓄力槽）、`N / B` 与 `Shift + 滚轮` 切换法术。
- **巫术学联动模式**（已安装 `Electroblob's Wizardry Redux`）：法器自动升级为大师级法杖并预装「记忆碎片」与「圣光降临」；两个法术同时注册为正式巫术学法术，自带法术书、生存合成配方、战利品与村民交易。
- **仅作为巫术学法术附属使用**：在 `config/focus-common.toml` 中设置 `enableFocusItem = false`（兼容 `Configured` 游戏内可视化配置），即可隐藏并禁用 `focus:focus` 物品、合成配方、独立 HUD/法力与浮空音效干预，**仅保留两大法术、法术书、3D 特效与 YSM 3.0 裸手施法联动**！

---

## 合成配方 / Crafting Recipes

| 物品 | 配方 | 说明 |
| --- | --- | --- |
| **法器 (`focus:focus`)** | 无序合成：木棍 + 紫水晶碎片 + 线 | 受 `enableFocusItem` 动态开关控制（修改配置即时生效，无需重载数据包） |
| **法术书：记忆碎片** | 有序合成：上下玻璃、左右魔法水晶、中间书 | 仅在安装 `Electroblob's Wizardry Redux` 时启用 |
| **法术书：圣光降临** | 有序合成：上萤石粉、下金锭、左右魔法水晶、中间书 | 仅在安装 `Electroblob's Wizardry Redux` 时启用 |

---

## 配置文件 / Configuration (`config/focus-common.toml`)

```toml
[general]
# 设为 false 可关闭法器物品及独立 HUD/法力/浮空效果，纯作为巫术学双法术附属模组运行
enableFocusItem = true

[first_person_compat]
# 仅在配合 FirstPersonModel 与较矮自定义 YSM 角色模型时可按需开启
enableFirstPersonHeightOffset = false
firstPersonCameraOffsetY = -0.22
```

---

## 模组兼容与联动 / Compatibility

- **必需**：Minecraft `1.20.1` + Forge `>= 47`（兼容 NeoForge 1.20.1）
- **可选联动**：
  - **Electroblob's Wizardry Redux** (`ebwizardry`)：完整注册 `focus:holy_light` 与 `focus:glass_shard` 法术、法术书与法杖支持。
  - **Yes Steve Model (YSM) 3.0** (`ysm`)：内置 `FocusYsm3Component.bin`，提供 `focus.is_caster`、`focus.is_offhand_caster`、`focus.is_wand`、`focus.is_scroll`、`focus.cast_phase`、`focus.cast_action`、`focus.cast_hand`、`focus.style` Molang 查询，适配支持裸手施法的 YSM 3.0 模型（如 **光 Zero / Hikari Zero**）。
  - **Iris / Oculus 光影**：所有 3D 法术特效均经过 `VanillaPlus` 等光影管线验证，正常发光且不发黑。

---

## 管理员调试指令 / OP Commands

- `/focus cast holy_light` / `/focus cast holy_charge` / `/focus cast glass_shard [1..7]`（需 OP 权限 2）
- `/focus bind`（需 OP 权限 2，将两个法术快速绑定至手持法杖）
- `/focus hud preview on|off|next|prev`（需 OP 权限 2）
- `/focus preview <point|up|imbue|down|charge|channel|off>` & `/focus cam <iso|close|far|off>`（仅客户端视角/施法动作预览）

---

## 从源码构建 / Building from Source

```bash
# 1. 将编译期软依赖 jar 放入 libs/（或通过 -PlibsDir 指定你的 mods 目录）：
#    - electroblobs-wizardry-redux-0.8.10-forge.jar
#    - ysm-3.0-snap2-forge+mc1.20.1.jar
./gradlew clean build
# 输出位于 build/libs/holy-light-and-shards-1.0.0.jar
```

---

## English Summary

**Holy Light & Shards** (`modId: focus`, Minecraft `1.20.1` Forge) adds two shader-safe 3D-VFX spells — **Holy Light Descent** (sky-piercing 210-block golden pillar with wall-piercing / overhang-locking / cliff-safe ground aim, 12 knockback-free vertical column damage, and water-washable fragile block clearing) and **Memory Glass Shard** (hold-to-channel faceted prismatic crystal shards with smooth orbit-free crosshair guidance and full arrow-parity interactions including End Crystals, Ender Dragon, Target Blocks, Wooden Buttons, Pressure Plates, and Tripwires) — plus an optional **Spellcasting Focus** item.

Works both **standalone** and with **Electroblob's Wizardry Redux**. Set `enableFocusItem = false` in `config/focus-common.toml` to disable the Focus item/standalone HUD and run purely as a clean Wizardry Redux spell addon. Includes native **Yes Steve Model (YSM) 3.0** Molang queries (`focus.*`) for bare-hand spellcasting animations.

---

## 许可协议 / License

本项目基于 [MIT License](LICENSE) 开源。

---

## 免责声明与维护说明 / Disclaimer & Maintenance

- **免责声明**：本作品按「现状（AS IS）」免费开源提供，安装或更新前请务必备份游戏存档；作者不对因版本冲突、模组组合或使用本作品造成的任何存档损坏或其他损失承担责任。
- **维护说明**：本项目为个人兴趣作品，**随缘维护**，不保证回复或修复所有 Issue，也不承诺跟进后续 Minecraft / Forge / 联动模组版本迁移；欢迎在遵守 MIT 许可协议的前提下自行 Fork 修改或移植。

*Disclaimer & Maintenance: Provided "AS IS" under the MIT License — please back up your worlds before installing. This is a casual personal hobby project maintained on a best-effort basis with no guarantee of ongoing updates or future version ports; forks and PRs are welcome under the license.*
