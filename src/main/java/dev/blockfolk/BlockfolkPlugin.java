package dev.blockfolk;

import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import dev.blockfolk.command.BlockfolkCommand;
import dev.blockfolk.dialog.DialogService;
import dev.blockfolk.gui.SceneGuiService;
import dev.blockfolk.gui.GuiService;
import dev.blockfolk.gui.RouteGuiService;
import dev.blockfolk.model.NamedLocation;
import dev.blockfolk.input.ChatInputService;
import dev.blockfolk.integration.beautyquests.BeautyQuestsIntegration;
import dev.blockfolk.model.BehaviourEvent;
import dev.blockfolk.model.NpcDefinition;
import dev.blockfolk.repository.SceneRepository;
import dev.blockfolk.repository.LocationRepository;
import dev.blockfolk.repository.NpcDefinitionRepository;
import dev.blockfolk.repository.NpcInstanceRepository;
import dev.blockfolk.repository.RouteRepository;
import dev.blockfolk.runtime.NativeNpcNavigationService;
import dev.blockfolk.runtime.NpcBehaviourService;
import dev.blockfolk.runtime.NpcCombatService;
import dev.blockfolk.runtime.NpcConversationService;
import dev.blockfolk.runtime.NpcInstanceRegistry;
import dev.blockfolk.runtime.NpcQuestionService;
import dev.blockfolk.runtime.NpcRenderer;
import dev.blockfolk.runtime.PaperMannequinNpcRenderer;
import dev.blockfolk.runtime.RouteMovementService;
import dev.blockfolk.util.ResolvedSkin;
import dev.blockfolk.util.SkinResolver;
import dev.blockfolk.util.SkinTextureUtil;
import dev.blockfolk.ai.AiControlService;
import dev.blockfolk.ai.NpcConversationSettings;
import dev.blockfolk.ai.AiMemoryStore;
import dev.blockfolk.ai.OpenRouterClient;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;

public final class BlockfolkPlugin extends JavaPlugin {
    private dev.blockfolk.api.TransientNpcService transientNpcService;

    private dev.blockfolk.api.NpcService npcService;

    public dev.blockfolk.api.TransientNpcService getTransientNpcService() {
        return transientNpcService;
    }

    /**
     * The persistent NPCs administrators placed, for other plugins; null until
     * Blockfolk is enabled.
     */
    public dev.blockfolk.api.NpcService getNpcService() {
        return npcService;
    }

    private NpcDefinitionRepository definitionRepository;
    private NpcInstanceRepository instanceRepository;
    private RouteRepository routeRepository;
    private LocationRepository locationRepository;
    private SceneRepository sceneRepository;
    private dev.blockfolk.repository.FighterAttackRepository fighterAttackRepository;
    private dev.blockfolk.gui.AbilitiesGuiService abilitiesGuiService;
    private NpcInstanceRegistry instanceRegistry;
    private NpcRenderer npcRenderer;
    private NativeNpcNavigationService navigationService;
    private dev.blockfolk.runtime.RouteLegStore routeLegStore;
    private DialogService dialogService;
    private ChatInputService chatInputService;
    private GuiService guiService;
    private RouteGuiService routeGuiService;
    private SceneGuiService sceneGuiService;
    private dev.blockfolk.runtime.SceneService sceneService;
    private dev.blockfolk.runtime.SceneTaskService taskService;
    private RouteMovementService routeMovementService;
    private dev.blockfolk.runtime.NpcVehicleService vehicleService;
    private dev.blockfolk.runtime.NpcChunkLoadService chunkLoadService;
    private NpcCombatService combatService;
    private dev.blockfolk.repository.ShopRepository shopRepository;
    private dev.blockfolk.repository.ShopStateRepository shopStateRepository;
    private dev.blockfolk.runtime.NpcShopService shopService;
    private dev.blockfolk.gui.ShopGuiService shopGuiService;
    private dev.blockfolk.gui.ShopStorefront shopStorefront;
    private dev.blockfolk.gui.ShopSettingsGuiService shopSettingsGuiService;
    private NpcBehaviourService behaviourService;
    private NpcQuestionService questionService;
    private SkinResolver skinResolver;
    private AiControlService aiControlService;
    private BeautyQuestsIntegration beautyQuestsIntegration;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        definitionRepository = new NpcDefinitionRepository(this);
        instanceRepository = new NpcInstanceRepository(this);
        routeRepository = new RouteRepository(this);
        locationRepository = new LocationRepository(this);
        sceneRepository = new SceneRepository(this);
        fighterAttackRepository = new dev.blockfolk.repository.FighterAttackRepository(this);
        shopRepository = new dev.blockfolk.repository.ShopRepository(this);
        shopStateRepository = new dev.blockfolk.repository.ShopStateRepository(this);
        npcRenderer = new PaperMannequinNpcRenderer(this,
                new dev.blockfolk.runtime.HealthBar.Settings(getConfig().getBoolean("health-bars.enabled", true),
                        getConfig().getDouble("health-bars.view-distance",
                                dev.blockfolk.runtime.HealthBar.DEFAULT_VIEW_DISTANCE)));
        navigationService = new NativeNpcNavigationService(this);
        transientNpcService = new dev.blockfolk.api.TransientNpcService(this, npcRenderer, navigationService);
        dialogService = new DialogService(this);
        instanceRegistry = new NpcInstanceRegistry(this, definitionRepository, instanceRepository, npcRenderer,
                navigationService, dialogService);
        dialogService.setLineDisplay(npcRenderer::setDialogLine);
        chatInputService = new ChatInputService(this, getConfig().getInt("chat-input-timeout-seconds", 60));
        skinResolver = new SkinResolver(getName() + "/" + getPluginMeta().getVersion(),
                getConfig().getString("mineskin-api-key", ""));
        routeGuiService = new RouteGuiService(this, routeRepository, locationRepository, definitionRepository,
                instanceRegistry, chatInputService, this::openMainGui);
        routeLegStore = new dev.blockfolk.runtime.RouteLegStore();
        routeGuiService.setRouteLegs(routeLegStore,
                new dev.blockfolk.runtime.RouteLegProbe(this, navigationService, routeLegStore));
        sceneGuiService = new SceneGuiService(this, sceneRepository, definitionRepository, locationRepository,
                chatInputService, this::openMainGui);
        guiService = new GuiService(this, definitionRepository, routeRepository, instanceRegistry, chatInputService,
                skinResolver, routeGuiService::openRoutes, routeGuiService::openNpcRoutes, routeGuiService::createRoute,
                routeGuiService::beginEditing, sceneRepository, locationRepository);
        guiService.setSceneNavigation(sceneGuiService);
        sceneGuiService.setGuiService(guiService);
        routeGuiService.setSceneRepository(sceneRepository);
        abilitiesGuiService = new dev.blockfolk.gui.AbilitiesGuiService(this, fighterAttackRepository, chatInputService,
                this::openMainGui);
        guiService.setAbilitiesGuiService(abilitiesGuiService);
        shopService = new dev.blockfolk.runtime.NpcShopService(this, shopRepository, shopStateRepository,
                createShopEconomy());
        shopStorefront = new dev.blockfolk.gui.ShopStorefront(shopRepository, shopService);
        shopService.setStorefront(shopStorefront);
        shopSettingsGuiService = new dev.blockfolk.gui.ShopSettingsGuiService(shopRepository, shopService,
                chatInputService);
        shopGuiService = new dev.blockfolk.gui.ShopGuiService(this, shopRepository, shopService, chatInputService,
                definitionRepository, routeRepository, this::openMainGui);
        shopGuiService.setSettings(shopSettingsGuiService);
        guiService.setShopGuiService(shopGuiService);
        shopGuiService.setSceneRepository(sceneRepository);
        shopGuiService.setInstanceRegistry(instanceRegistry);
        routeGuiService.setWaypointActionOpener(guiService::openWaypointActions);
        routeGuiService.setNpcMenuOpener(guiService::openEditor);
        routeGuiService.setActionSummarizer(guiService::actionSummary);
        guiService.setLocationsOpener(routeGuiService::openLocationsFromMain);
        routeGuiService.setLocationPreviewActive(
                player -> guiService.isSelectingMoveToWaypoint(player) || sceneGuiService.isSelectingArea(player));
        combatService = new NpcCombatService(this, definitionRepository, instanceRegistry, navigationService,
                fighterAttackRepository);
        combatService.setHealthRegeneration(dev.blockfolk.runtime.HealthRegeneration.fromConfig(
                getConfig().getBoolean("health-regeneration.enabled", true),
                getConfig().getInt("health-regeneration.delay-seconds",
                        dev.blockfolk.runtime.HealthRegeneration.DEFAULT_DELAY_SECONDS),
                getConfig().getInt("health-regeneration.seconds-to-full",
                        dev.blockfolk.runtime.HealthRegeneration.DEFAULT_SECONDS_TO_FULL)));
        questionService = new NpcQuestionService(this, instanceRegistry, chatInputService,
                getConfig().getInt("question-timeout-seconds", 30));
        chatInputService.setBeforeRequest(questionService::cancelForAdminInput);
        behaviourService = new NpcBehaviourService(this, definitionRepository, instanceRegistry, dialogService,
                questionService, getConfig().getInt("proximity-transition-cooldown-seconds", 3));
        behaviourService.setCombatService(combatService);
        npcService = new dev.blockfolk.api.NpcService(this, instanceRegistry, definitionRepository, behaviourService);
        dev.blockfolk.runtime.NpcPerception perception = new dev.blockfolk.runtime.NpcPerception(instanceRegistry,
                getConfig().getBoolean("perception.line-of-sight", true), getConfig().getDouble(
                        "perception.awareness-range", dev.blockfolk.runtime.NpcPerception.DEFAULT_AWARENESS_RANGE));
        behaviourService.setPerception(perception);
        behaviourService.setShopService(shopService);
        behaviourService.setLocationResolver(key -> locationRepository.find(key).map(NamedLocation::location));
        routeGuiService.setBehaviourService(behaviourService);
        OpenRouterClient openRouterClient = new OpenRouterClient(
                getConfig().getString("openrouter.endpoint", "https://openrouter.ai/api/v1/chat/completions"),
                getConfig().getString("openrouter.api-key", ""), getConfig().getString("openrouter.model", ""),
                getConfig().getInt("openrouter.timeout-seconds", 17), getConfig().getInt("openrouter.max-tokens", 1600),
                getConfig().getString("openrouter.reasoning-effort", "low"));
        aiControlService = new AiControlService(this, definitionRepository, instanceRegistry, combatService,
                locationRepository, openRouterClient, getConfig().getInt("ai-control.invocation-cooldown-seconds", 2),
                getConfig().getInt("ai-control.conversation-history-limit", AiMemoryStore.DEFAULT_MAX_MESSAGES));
        behaviourService.setAiControlService(aiControlService);
        aiControlService.setPerception(perception);
        NpcConversationService conversationService = new NpcConversationService(this, definitionRepository,
                instanceRegistry,
                new NpcConversationSettings(
                        getConfig().getInt("ai-control.npc-conversations.max-replies",
                                NpcConversationSettings.DEFAULT_MAX_REPLIES),
                        getConfig().getInt("ai-control.npc-conversations.max-duration-seconds",
                                NpcConversationSettings.DEFAULT_MAX_DURATION_SECONDS),
                        getConfig().getInt("ai-control.npc-conversations.cooldown-seconds",
                                NpcConversationSettings.DEFAULT_COOLDOWN_SECONDS),
                        getConfig().getDouble("ai-control.npc-conversations.reply-delay-seconds",
                                NpcConversationSettings.DEFAULT_REPLY_DELAY_SECONDS),
                        getConfig().getDouble("ai-control.npc-conversations.hearing-range",
                                NpcConversationSettings.DEFAULT_HEARING_RANGE),
                        getConfig().getDouble("ai-control.npc-conversations.player-range",
                                NpcConversationSettings.DEFAULT_PLAYER_RANGE)));
        conversationService.setAiControlService(aiControlService);
        conversationService.setPerception(perception);
        behaviourService.setConversationService(conversationService);
        aiControlService.setRouteState(
                // Its own routes and the zones it is sent to; not every zone in
                // the world, which would let the AI walk NPCs anywhere.
                definition -> routeRepository.findAll().stream()
                        .filter(route -> route.isOwnedBy(definition.getKey())
                                || route.isZone() && definition.getReferencedRouteKeys().contains(route.getKey()))
                        .map(route -> new dev.blockfolk.ai.AiRouteOption(route.getKey(), route.getDisplayName(),
                                route.getPoints().size(), route.isZone()))
                        .toList(),
                behaviourService::currentRouteKey, behaviourService::isRoutePaused);
        aiControlService.setNavigationPurpose((instance, definition) -> {
            if (combatService.isEngaged(instance)) {
                return "a combat destination";
            }
            if (behaviourService.isFollowing(instance)) {
                return "the player it is following";
            }
            if (behaviourService.isMovingTo(instance)) {
                return "a chosen destination";
            }
            return behaviourService.hasRoute(instance, definition) ? "the next route waypoint" : "a destination";
        });
        guiService.setAiControlService(aiControlService);
        combatService.setBehaviourService(behaviourService);
        combatService.setOutcomeListener(aiControlService::noteOutcome);
        combatService.setObservationListener(aiControlService::noteObservation);
        guiService.setBehaviourService(behaviourService);
        instanceRegistry.setSpawnListener((instance, definition) -> {
            behaviourService.forget(instance);
            // A respawned NPC walks its route afresh, also one that had finished it.
            routeMovementService.resetProgress(instance);
            behaviourService.trigger(BehaviourEvent.SPAWN, instance, null);
        });
        sceneService = new dev.blockfolk.runtime.SceneService(this, sceneRepository, definitionRepository,
                instanceRegistry, behaviourService, getConfig().getBoolean("scenes.notify-skipped", true));
        sceneService.setCombatService(combatService);
        sceneService.setReturnTeleportDistance(getConfig().getDouble("scenes.return-teleport-distance", 48));
        sceneService.setLocationResolver(key -> locationRepository.find(key).map(NamedLocation::location));
        behaviourService.setSceneService(sceneService);
        navigationService.setKeepActive(sceneService::isCast);
        conversationService.setQuietFilter(sceneService::suppressesAi);
        aiControlService.setSceneContext(sceneService::aiContext);
        sceneGuiService.setSceneService(sceneService);
        dev.blockfolk.runtime.PlayerTaskText taskText = new dev.blockfolk.runtime.PlayerTaskText(definitionRepository,
                sceneRepository, key -> locationRepository.find(key).map(NamedLocation::displayName));
        taskService = new dev.blockfolk.runtime.SceneTaskService(this, instanceRegistry, definitionRepository,
                sceneService, taskText);
        taskService.setLocationResolver(key -> locationRepository.find(key).map(NamedLocation::location));
        behaviourService.setTaskService(taskService);
        guiService.setTaskEditor(new dev.blockfolk.gui.PlayerTaskGuiService(this, chatInputService,
                definitionRepository, sceneRepository, locationRepository, taskText));
        routeMovementService = new RouteMovementService(this, definitionRepository, routeRepository, instanceRegistry,
                combatService, behaviourService, routeLegStore);
        behaviourService.setRouteMovementService(routeMovementService);
        instanceRegistry.setRelocationListener(routeMovementService::resetProgress);
        vehicleService = new dev.blockfolk.runtime.NpcVehicleService(this, definitionRepository, instanceRegistry);
        vehicleService.setBusyCheck(combatService::isEngaged);
        vehicleService.setWalkingCheck(behaviourService::isMovingTo);
        // After a ride the route restarts from the waypoint nearest the drop-off.
        vehicleService.setExitListener(routeMovementService::resetProgress);
        vehicleService.setRequestedBoardListener(behaviourService::finishVehicleWalk);
        vehicleService.setOutcomeListener(aiControlService::noteOutcome);
        behaviourService.setVehicleService(vehicleService);
        chunkLoadService = new dev.blockfolk.runtime.NpcChunkLoadService(this, definitionRepository, instanceRegistry,
                navigationService,
                getConfig().getInt("chunk-loading.radius", dev.blockfolk.runtime.NpcChunkLoadService.DEFAULT_RADIUS));
        sceneService.setChunkLoader(chunkLoadService);
        instanceRegistry.setChunkLoader(chunkLoadService);
        dev.blockfolk.runtime.DeletedNpcSweeper deletedNpcSweeper = new dev.blockfolk.runtime.DeletedNpcSweeper(this);
        instanceRegistry.setSweeper(deletedNpcSweeper);
        getServer().getPluginManager().registerEvents(deletedNpcSweeper, this);
        deletedNpcSweeper.sweepLoaded();
        instanceRegistry.setRemovalListener(instance -> {
            behaviourService.forget(instance);
            vehicleService.forget(instance);
        });

        routeRepository.loadAll();
        locationRepository.loadAll();
        sceneRepository.loadAll();
        fighterAttackRepository.loadAll();
        shopRepository.loadAll();
        shopStateRepository.loadAll();
        definitionRepository.loadAll();
        routeRepository.migrateOwnership(definitionRepository.findAll(), definitionRepository::save);
        int migratedShops = shopRepository.migrateLegacyShops(definitionRepository.takeLegacyShops(),
                definitionRepository.findAll(), definitionRepository::save, routeRepository.findAll(),
                routeRepository::save);
        if (migratedShops > 0) {
            // Persist the library before the presets drop their old shop sections.
            shopRepository.flush();
            getLogger().info(() -> "Moved " + migratedShops + " NPC shop(s) into the shared shop library.");
        }
        int migratedScenes = sceneRepository.migrateCustomEvents(definitionRepository.findAll(),
                definitionRepository::save);
        if (migratedScenes > 0)
            getLogger().info(() -> "Turned " + migratedScenes + " custom event(s) into scenes.");
        instanceRegistry.loadPersistedInstances();

        if (getServer().getPluginManager().isPluginEnabled("BeautyQuests")) {
            try {
                beautyQuestsIntegration = new BeautyQuestsIntegration(this, definitionRepository, instanceRegistry,
                        behaviourService);
                beautyQuestsIntegration.setClickClaim(taskService::claimsClick);
                beautyQuestsIntegration.register();
                instanceRegistry.setRemovalListener(instance -> {
                    behaviourService.forget(instance);
                    vehicleService.forget(instance);
                    beautyQuestsIntegration.npcRemoved(instance);
                });
            } catch (LinkageError | RuntimeException exception) {
                beautyQuestsIntegration = null;
                getLogger().log(Level.WARNING, "BeautyQuests was detected, but its integration could not be enabled.",
                        exception);
            }
        }

        BlockfolkCommand executor = new BlockfolkCommand(definitionRepository, instanceRegistry, guiService,
                routeGuiService, sceneGuiService, sceneService, behaviourService, locationRepository, aiControlService,
                shopRepository, shopService, shopGuiService, this);
        executor.setTaskService(taskService);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> event.registrar()
                .register("blockfolk", "Opens and controls Blockfolk.", java.util.List.of("bf"), executor));

        getServer().getPluginManager().registerEvents(guiService, this);
        getServer().getPluginManager().registerEvents(guiService.getVariantGuiService(), this);
        getServer().getPluginManager().registerEvents(abilitiesGuiService, this);
        getServer().getPluginManager().registerEvents(shopGuiService, this);
        getServer().getPluginManager().registerEvents(shopSettingsGuiService, this);
        getServer().getPluginManager().registerEvents(shopStorefront, this);
        getServer().getPluginManager().registerEvents(shopService, this);
        getServer().getPluginManager().registerEvents(routeGuiService, this);
        getServer().getPluginManager().registerEvents(sceneGuiService, this);
        getServer().getPluginManager().registerEvents(chatInputService, this);
        getServer().getPluginManager().registerEvents(questionService, this);
        getServer().getPluginManager().registerEvents(combatService, this);
        getServer().getPluginManager().registerEvents(behaviourService, this);
        getServer().getPluginManager().registerEvents(taskService, this);
        getServer().getPluginManager().registerEvents(guiService.getTaskEditor(), this);
        getServer().getPluginManager().registerEvents(guiService.getGiveItemEditor(), this);
        getServer().getPluginManager().registerEvents(new dev.blockfolk.gui.ItemPickerMenu(), this);
        getServer().getPluginManager().registerEvents(instanceRegistry, this);
        getServer().getPluginManager().registerEvents(vehicleService, this);
        getServer().getPluginManager().registerEvents(chunkLoadService, this);

        npcRenderer.start();
        dialogService.start();
        routeGuiService.start();
        instanceRegistry.spawnAll();
        resolveStoredExternalSkins();
        combatService.start();
        questionService.start();
        behaviourService.start();
        routeMovementService.start();
        sceneService.start();
        taskService.start();
        vehicleService.start();
        chunkLoadService.start();
        shopService.start();
        getLogger().info(() -> "Blockfolk enabled with " + definitionRepository.findAll().size() + " NPC definitions.");
    }

    @Override
    public void onDisable() {
        if (transientNpcService != null)
            transientNpcService.shutdown();
        if (guiService != null) {
            guiService.stop();
        }
        if (sceneGuiService != null)
            sceneGuiService.stop();
        if (combatService != null) {
            combatService.stop();
        }
        if (sceneService != null) {
            sceneService.stop();
        }
        if (taskService != null) {
            taskService.stop();
        }
        if (behaviourService != null) {
            behaviourService.stop();
        }
        if (questionService != null) {
            questionService.stop();
        }
        if (routeGuiService != null) {
            routeGuiService.stop();
        }
        if (routeMovementService != null) {
            routeMovementService.stop();
        }
        if (vehicleService != null) {
            vehicleService.stop();
        }
        if (chatInputService != null) {
            chatInputService.cancelAll();
        }
        if (instanceRegistry != null) {
            try {
                instanceRegistry.saveAndDespawnAll();
            } catch (RuntimeException exception) {
                getLogger().log(Level.SEVERE, "Failed to save NPC instances during shutdown.", exception);
            }
        }
        // Release tickets only after the NPCs were saved and despawned.
        if (chunkLoadService != null)
            chunkLoadService.stop();
        if (definitionRepository != null)
            definitionRepository.flush();
        if (instanceRepository != null)
            instanceRepository.flush();
        if (routeRepository != null)
            routeRepository.flush();
        if (locationRepository != null)
            locationRepository.flush();
        if (sceneRepository != null)
            sceneRepository.flush();
        if (fighterAttackRepository != null)
            fighterAttackRepository.flush();
        if (shopService != null)
            shopService.stop();
        if (shopRepository != null)
            shopRepository.flush();
        if (shopStateRepository != null)
            shopStateRepository.flush();
        if (dialogService != null) {
            dialogService.stop();
        }
        if (npcRenderer != null) {
            npcRenderer.stop();
        }
    }

    /**
     * Money for shop trades through Vault when it is installed. Vault's classes are
     * only touched when the plugin is present, so Blockfolk runs without it.
     */
    private dev.blockfolk.runtime.ShopEconomy createShopEconomy() {
        if (getServer().getPluginManager().getPlugin("Vault") == null)
            return dev.blockfolk.runtime.ShopEconomy.none();
        try {
            return new dev.blockfolk.runtime.VaultShopEconomy();
        } catch (LinkageError exception) {
            getLogger().log(Level.WARNING, "Vault was found, but its economy API could not be loaded.", exception);
            return dev.blockfolk.runtime.ShopEconomy.none();
        }
    }

    private void openMainGui(Player player) {
        guiService.openMain(player);
    }

    private void resolveStoredExternalSkins() {
        for (NpcDefinition definition : definitionRepository.findAll()) {
            for (dev.blockfolk.model.NpcSkin skin : definition.getSkins()) {
                String skinUrl = skin.url();
                if (skinUrl == null || skin.textureValue() != null || SkinTextureUtil.isMinecraftTextureUrl(skinUrl))
                    continue;
                skinResolver.resolve(skinUrl).whenComplete((resolved, error) -> Bukkit.getScheduler().runTask(this,
                        () -> finishStoredSkinResolution(definition.getKey(), skinUrl, resolved, error)));
            }
        }
        for (dev.blockfolk.model.NpcInstance instance : instanceRegistry.findAll()) {
            String skinUrl = instance.getSkinUrl();
            if (skinUrl == null || instance.getSkinTextureValue() != null
                    || SkinTextureUtil.isMinecraftTextureUrl(skinUrl)) {
                continue;
            }
            java.util.UUID instanceId = instance.getId();
            skinResolver.resolve(skinUrl).whenComplete((resolved, error) -> Bukkit.getScheduler().runTask(this,
                    () -> finishStoredVariantSkinResolution(instanceId, skinUrl, resolved, error)));
        }
    }

    private void finishStoredVariantSkinResolution(java.util.UUID instanceId, String requestedUrl,
            ResolvedSkin resolved, Throwable error) {
        if (error != null) {
            getLogger().log(Level.WARNING, "Could not process the stored skin for NPC variant " + instanceId, error);
            return;
        }
        instanceRegistry.findById(instanceId).ifPresent(instance -> {
            if (!requestedUrl.equals(instance.getSkinUrl()))
                return;
            instance.setResolvedSkin(requestedUrl, resolved.textureValue(), resolved.textureSignature());
            instanceRegistry.save(instance);
            instanceRegistry.refreshInstance(instance);
            getLogger().info(() -> "Processed the external skin for NPC variant " + instanceId + ".");
        });
    }

    private void finishStoredSkinResolution(String definitionKey, String requestedUrl, ResolvedSkin resolved,
            Throwable error) {
        if (error != null) {
            getLogger().log(Level.WARNING, "Could not process the stored skin for NPC " + definitionKey, error);
            return;
        }
        definitionRepository.find(definitionKey).ifPresent(definition -> {
            // Preserve the configured source URL; only the resolved texture data
            // needs to come from MineSkin.
            if (!definition.applyResolvedSkin(requestedUrl, resolved.textureValue(), resolved.textureSignature()))
                return;
            definitionRepository.save(definition);
            instanceRegistry.refreshDefinition(definition);
            getLogger().info(() -> "Processed the external skin for NPC " + definitionKey + ".");
        });
    }
}
