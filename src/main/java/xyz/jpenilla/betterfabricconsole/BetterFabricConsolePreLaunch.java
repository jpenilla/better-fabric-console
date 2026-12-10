/*
 * This file is part of Better Fabric Console, licensed under the MIT License.
 *
 * Copyright (c) 2026 Jason Penilla
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package xyz.jpenilla.betterfabricconsole;

import com.mojang.logging.LogUtils;
import io.papermc.pearl.console.log4j.ConsoleShutdown;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.plugins.util.PluginRegistry;
import org.apache.logging.log4j.core.config.plugins.util.PluginType;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.hocon.HoconConfigurationLoader;
import xyz.jpenilla.betterfabricconsole.configuration.Config;
import xyz.jpenilla.betterfabricconsole.configuration.Log4jConfigManager;

import static java.util.Objects.requireNonNull;

@NullMarked
public final class BetterFabricConsolePreLaunch implements PreLaunchEntrypoint {
  private static final Logger LOGGER = LogUtils.getLogger();
  private static @Nullable BetterFabricConsolePreLaunch INSTANCE;
  /**
   * Stops logging and restores the terminal on exits before vanilla's shutdown hook is registered,
   * which takes over from it (see {@code MainMixin}).
   */
  private static final Thread EARLY_SHUTDOWN_HOOK = new Thread(ConsoleShutdown::shutdown, "Better Fabric Console Shutdown");

  private @Nullable ModContainer modContainer;
  private @Nullable Config config;
  private @Nullable Log4jConfigManager log4jConfigManager;

  @Override
  public void onPreLaunch() {
    INSTANCE = this;
    // Logging and the terminal are shut down at the end of the server's own shutdown hook, not by Log4j's and JLine's.
    ConsoleShutdown.disableDefaultHooks();
    Runtime.getRuntime().addShutdownHook(EARLY_SHUTDOWN_HOOK);
    try {
      loadPluginsFromClassLoader(BetterFabricConsolePreLaunch.class.getClassLoader());
    } catch (final ReflectiveOperationException e) {
      LOGGER.error("Failed to load extra Log4j2 plugins", e);
    }

    this.modContainer = FabricLoader.getInstance().getModContainer("better-fabric-console")
      .orElseThrow(() -> new IllegalStateException("Could not find mod container for better-fabric-console"));
    this.log4jConfigManager = new Log4jConfigManager(this.configDir(), this.modContainer());
    this.loadModConfig();
    final Path log4jConfigPath = this.log4jConfigManager.prepareConfig();
    Configurator.reconfigure(log4jConfigPath.toUri());
  }

  private Path configDir() {
    final Path dir = FabricLoader.getInstance().getConfigDir()
      .resolve(this.modContainer().getMetadata().getId());
    if (!Files.exists(dir)) {
      try {
        Files.createDirectories(dir);
      } catch (final IOException ex) {
        throw new RuntimeException("Failed to create config directory", ex);
      }
    }
    if (!Files.isDirectory(dir)) {
      throw new IllegalStateException("Config directory is not a directory!");
    }
    return dir;
  }

  private void loadModConfig() {
    final Path oldConfigFile = FabricLoader.getInstance().getConfigDir()
      .resolve(this.modContainer().getMetadata().getId() + ".conf");

    final Path configFile = this.configDir()
      .resolve(this.modContainer().getMetadata().getId() + ".conf");

    if (Files.exists(oldConfigFile)) {
      if (Files.exists(configFile)) {
        LOGGER.warn("Both {} and {} exist, using {}", oldConfigFile, configFile, configFile);
      } else {
        try {
          Files.move(oldConfigFile, configFile);
        } catch (final IOException ex) {
          throw new RuntimeException("Failed to migrate old config file", ex);
        }
      }
    }

    final HoconConfigurationLoader loader = HoconConfigurationLoader.builder()
      .path(configFile)
      .build();
    try {
      final CommentedConfigurationNode load = loader.load();
      this.config = load.get(Config.class);
      loader.save(loader.createNode(node -> node.set(this.config)));
    } catch (final IOException ex) {
      throw new RuntimeException("Failed to load config", ex);
    }
  }

  public Config config() {
    if (this.config == null) {
      throw new IllegalStateException("Config not loaded!");
    }
    return this.config;
  }

  public ModContainer modContainer() {
    return requireNonNull(this.modContainer);
  }

  public Log4jConfigManager log4jConfigManager() {
    return requireNonNull(this.log4jConfigManager);
  }

  /**
   * Removes the early shutdown hook, for vanilla's to take over.
   */
  public static void removeEarlyShutdownHook() {
    Runtime.getRuntime().removeShutdownHook(EARLY_SHUTDOWN_HOOK);
  }

  @SuppressWarnings("unchecked")
  private static void loadPluginsFromClassLoader(final ClassLoader loader) throws ReflectiveOperationException {
    final PluginRegistry registry = PluginRegistry.getInstance();
    final Method decodeCacheFiles = PluginRegistry.class.getDeclaredMethod("decodeCacheFiles", ClassLoader.class);
    decodeCacheFiles.setAccessible(true);
    final Map<String, List<PluginType<?>>> newPlugins =
      (Map<String, List<PluginType<?>>>) decodeCacheFiles.invoke(registry, loader);
    final Map<String, List<PluginType<?>>> pluginsByCategory = registry.loadFromMainClassLoader();
    newPlugins.forEach((category, discoveredPlugins) -> {
      final List<PluginType<?>> forCategory = pluginsByCategory.computeIfAbsent(category, c -> discoveredPlugins);

      if (forCategory == discoveredPlugins) {
        return;
      }

      for (final PluginType<?> pluginType : discoveredPlugins) {
        if (!forCategory.contains(pluginType)) {
          forCategory.add(pluginType);
        }
      }
    });
  }

  public static BetterFabricConsolePreLaunch instance() {
    if (INSTANCE == null) {
      throw new IllegalStateException("BetterFabricConsolePreLaunch has not yet been initialized!");
    }
    return INSTANCE;
  }
}
