# NEXT — SPIKE-0.3.3

Проверено на mapped Minecraft `26.3`, Fabric API `0.162.0+26.3`: `javap`/bytecode и отдельный compile probe (Java 25, client compile classpath). Production-код не менялся.

## CORE

- **Слот пьедестала:** `ItemStack item = ItemStack.EMPTY`; в `saveAdditional(ValueOutput)` — `output.store("item", ItemStack.OPTIONAL_CODEC, item)`, в `loadAdditional(ValueInput)` — `input.read("item", ItemStack.OPTIONAL_CODEC).orElse(ItemStack.EMPTY)`. Оба вызова и `super` компилируются; codec сохраняет item/components, registry lookup предоставляет `ValueInput`.
- **Изменение/синхронизация:** после реального изменения `setChanged()` и `level.sendBlockUpdated(pos, oldState, newState, Block.UPDATE_ALL)`. `getUpdatePacket()` возвращает `ClientboundBlockEntityDataPacket.create(this)`, `getUpdateTag(HolderLookup.Provider)` содержит только `item`. В `stocks` применимы `ValueOutput.childrenList/list` и соответствующие `ValueInput`; их в update tag не включать.
- **Рука:** `player.getItemInHand(hand)`, `setItemInHand(hand, stack)`, `held.split(1)`; изъятие — через `player.getInventory().add(stack)` с очисткой слота только при успехе. Все переходы выполнять один раз на server thread; пустой слот — `EMPTY`, не `null`. При разрушении — единственный custom-drop путь содержимого, block item остаётся в self-loot.
- **Книга:** `stack.get(DataComponents.WRITTEN_BOOK_CONTENT)` возвращает `WrittenBookContent` либо `null`; `content.author()` — `String`. Это сохранённое авторское имя/ник, **не UUID** и не доказательство текущей личности; для прав владельца использовать UUID мастера, не автора книги.
- **Title/subtitle:** `new ClientboundSetTitleTextPacket(Component)` и `new ClientboundSetSubtitleTextPacket(Component)`; отправка `serverPlayer.connection.send(packet)`. Для 0.3.3 не нужны новые payload.
- **Защищённый выброс:** `ItemEntity.setTarget(UUID owner)` записывает `target`; `playerTouch` разрешает pickup только при равном UUID. Поле сохраняется как NBT `Owner` через `UUIDUtil.CODEC` и восстанавливается после reload. Привязка не имеет отдельного таймера: действует всё время жизни entity, обычный despawn — `age >= 6000` тиков (5 минут), если не задан другой срок. Это только фильтр подбора: не защищает от despawn, урона, огня/лавы, не доставляет предмет офлайн-владельцу и не мешает физике/слиянию само по себе.
- **Лучи:** сервер вызывает `<T extends ParticleOptions> int ServerLevel.sendParticles(T, double x,y,z, int count, double dx,dy,dz, double speed)`; для точек отрезка подходит `ParticleTypes.END_ROD`, `count=1`, нулевые spread/speed, интерполяция координат между пьедесталом и центром. Это визуальный эффект без изменения stacks и без client-only классов в main.

## CLIENT

- Следовать `ObeliskRenderer`: `BlockEntityRenderer<T,S extends BlockEntityRenderState>`, `S createRenderState()`, `extractRenderState(T,S,float,Vec3,ModelFeatureRenderer.CrumblingOverlay)` с `BlockEntityRenderState.extractBase(entity,state,crumbling)`, затем `submit(S,PoseStack,SubmitNodeCollector,CameraRenderState)`. Регистрация `BlockEntityRenderers.register(type, Renderer::new)` доступна через текущий classtweaker.
- Хранить в state готовый `ItemStackRenderState`, не entity/level. Resolver брать из `context.itemModelResolver()`; в extract: `updateForTopItem(renderState, stack.copy(), ItemDisplayContext.FIXED, entity.getLevel(), null, seed)`. В submit после transforms: `renderState.submit(poseStack, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, 0)`. Пустой результат проверять через `isEmpty()`.

**Не проверено runtime:** реальный кадр renderer, приём update packets двумя клиентами и сохранение/выгрузка мира — закрыть game tests CORE/CLIENT/TEST; compile probe эти сценарии не заменяет.
