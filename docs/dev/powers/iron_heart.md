# Development notes: Iron Heart (Железное Сердце), chestplate

Implementation notes for Claude and developers, split from [powers/iron_heart.md](../../powers/iron_heart.md). The Russian document holds the rules and numbers; this file holds hooks, state, tests, sizes and JSON keys.

### How to implement

**Набат (step 0.2.6, size M, 3 signs: bell, palm, chain; with the rider below the step is 1.25).**
- `ServerLivingEntityEvents.ALLOW_DEATH` runs before the totem check and does not restore health by itself (verified in the Fabric 6.0.4 bytecode): the listener sets `setHealth(1)` and returns `false`. Pin this down with a game test.
- The state is an enum `NORMAL / EDGE` with four outcomes. On the edge, the debt is read at the end of the damage chain (the true after-armor number, 0.2.6), not in `ALLOW_DAMAGE`; own damage type `veldar:debt` (bypasses armor, no knockback); temporary modifiers `MAX_HEALTH` -4 and `MOVEMENT_SPEED` -0.3; `ServerPlayerEvents.LEAVE` handles leaving the game; crouching players are checked every 2 ticks.
- The edge and the «Долг Ложа» are stored in the player's attachment and removed at login after a server crash: otherwise the player is left with 1 health and a reduced maximum.
- Tests: each outcome; "a bailout at debt 30 does not kill"; "leaving the game does not kill and does not reset the cooldown"; "server crash on the edge".
- After step 0.2.7, a mini-check: an evening with 2-3 friends on Железное Сердце and Гул Земли. Continue further only if an «обелиск смертника» appears after every death, no item is lost and Набат has neither killed nor made anyone immortal.

**Тяжёлый удар слабее (the chest rider; step 0.2.6, size S 0.25).**
- A rider on the M3 damage mixin (the damage helpers `getDamageAfterArmorAbsorb` / `getDamageAfterMagicAbsorb` (`LivingEntityMixin`, 0.2.4: the after-armor amount exists only there in 26.3)): it subtracts from the amount. Order: Заслон absorb, the rider, then the `ALLOW_DEATH` edge. A lethal heavy hit is cut first; the edge applies afterwards only if the cut hit is still lethal.
- Source allowlist: mob melee, mob projectile, explosion not caused by a player. Not on it: fall, fire, lava, periodic damage, anything from a player. The threshold (`min_damage`) and the cap (`max_cut`) are measured on the damage after armor; check where `hurtServer` has that value in 26.3 before coding.
- Lock: 30 ticks per wearer. The drop goes through the core: `ManaService.drip(player, power, "heavy_hit")` returns paid or вполсилы; in вполсилы the rider does not cut. Rules of the drop (line, hysteresis, creative, helpers): [dev/MANA_CORE.md](../MANA_CORE.md).
- Visible: rust-red particles on the chest and a chain clink at low volume (8 blocks). No noise event, so Ищейка does not hear the rider; the Набат bell does call it. Амулет накопления, Подпитка, Огрех and the Амулет возобновления do not touch the drop.

**Заслон (step 0.3.10, M, 2 signs).**
- `ALLOW_DAMAGE` on an ally (the source is not a player): cancel it and call `hurtServer` on the wearer with `0.5 * amount` of own type `veldar:oath` (the wearer's armor counts, no knockback); a flag guards against re-entry.
- Chains: `sendParticles` once every 4 ticks; allies via `PlayerLookup.around`; the "hit the wearer" mark in `RuntimeState` for 30 s.
- Order of checks on key press (`PowerDispatcher`): cooldown, эфир, remainder rule, application. A refusal spends nothing and does not start the cooldown.
- Step 0.3.10 goes together with Жажда (0.85 step). In version 0.3 the uptime of Заслон is measured.

**Порука (step 0.6.4, M, 2 signs).**
- `ALLOW_DEATH` on the friend (before the totem), `ALLOW_DAMAGE` for a 20-tick window.
- Placing the surety costs `mana 12`, `mana_class event`: order of checks on press is cooldown, эфир, remainder rule, application; without Эфир H refuses with no cooldown. The rescue itself (`ALLOW_DEATH`) never checks Эфир and is paid in hearts as before.
- The state `SURETY(wearer, friend, end)` lives in an attachment; after a server crash the surety is removed at login without penalty. `ServerPlayerEvents.LEAVE`: when the wearer leaves, the surety is removed without penalty.
- The node «Долг Ложа» (damage type `veldar:debt`, `MAX_HEALTH` modifier, sign) is shared with Набат.
- The death-rescue node (`ALLOW_DEATH`, one rescue per death) is shared with «Вернуть» of Бурелом: the order is Порука, then Вернуть. If Порука is on the friend, «Вернуть» stays silent and does not spend the soul.
- Key H: the dispatcher goes "hand first, then armor"; with a master weapon in hand, H does not reach the armor. Test: H on the armor with a crystal weapon in hand.
- An error in `ALLOW_DEATH` and in the damage types `veldar:debt`, `veldar:oath` amounts to death or immortality, plus persistence after a server crash.
- There are no vanilla effects: movement slowdown and the heart penalty go through `veldar:...` modifiers. An autotest checks that the list of effects on the player and on the target is unchanged.

### Settings

All numbers above are estimates and live in JSON. Shared switches: [../MANA_CORE.md](../MANA_CORE.md), section "Common settings in JSON". Keys of Железное Сердце:
- `forge: true` on Заслон enables the Амулет возобновления (cost 14 + `ceil(k x r x q)`, window and examples: [MANA_ECONOMY.md](../../MANA_ECONOMY.md), «Амулет возобновления»).
- `adds`: refinement 1 (`refine_1`) changes the number of Заслон allies, refinement 2 (`refine_2`) the cooldown of Порука.
- `iron_heart.heavy_hit {min_damage 3, cut 0.25, max_cut 3, lock_ticks 30, share 0.04}`: the rider. Порука: `mana 12`, `mana_class event`.
- Gifts and the numbers of shards and ingots are changed in JSON rows. Tuning numbers are approximate; the exact ones are set by the power.

### Tests of the rider and of Порука

- Below the line there is no cut. A player hit is not cut. The lock holds for 30 ticks.
- A lethal heavy hit is cut first; the edge then applies if the cut hit is still lethal. The effect list of the player is unchanged.
- Порука is refused without Эфир (no cooldown); a placed surety saves at Эфир 0.
