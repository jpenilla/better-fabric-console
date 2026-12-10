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
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.kyori.adventure.platform.modcommon.MinecraftServerAudiences;
import net.minecraft.DefaultUncaughtExceptionHandler;
import net.minecraft.server.dedicated.DedicatedServer;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import xyz.jpenilla.betterfabricconsole.command.ModCommands;
import xyz.jpenilla.betterfabricconsole.configuration.Config;
import xyz.jpenilla.betterfabricconsole.console.ConsoleCommandView;
import xyz.jpenilla.betterfabricconsole.console.MinecraftCommandCompleter;
import xyz.jpenilla.betterfabricconsole.console.MinecraftCommandHighlighter;
import xyz.jpenilla.betterfabricconsole.console.MinecraftConsoleParser;
import xyz.jpenilla.betterfabricconsole.console.ServerConsole;

@NullMarked
public final class BetterFabricConsole implements ModInitializer {
  public static final Logger LOGGER = LogUtils.getLogger();
  private static @Nullable BetterFabricConsole INSTANCE;
  private volatile @Nullable ConsoleCommandView consoleCommandView;
  private volatile @Nullable ServerConsole console;

  @Override
  public void onInitialize() {
    INSTANCE = this;
    CommandRegistrationCallback.EVENT.register(ModCommands::register);
    ServerLifecycleEvents.SERVER_STARTING.register(server -> this.initConsoleThread((DedicatedServer) server));
    ServerLifecycleEvents.SERVER_STOPPING.register(_ -> {
      final ServerConsole console = this.console;
      if (console != null) {
        console.stopping();
      }
    });
    // The console command view needs a level to build against, so the first build waits for the server to start.
    ServerLifecycleEvents.SERVER_STARTED.register(server -> {
      final @Nullable ConsoleCommandView view = this.consoleCommandView;
      if (view != null) {
        view.build();
      }
    });
    // The server's command tree is replaced on reload; rebuild right away.
    ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resourceManager, success) -> {
      final @Nullable ConsoleCommandView view = this.consoleCommandView;
      if (view != null) {
        view.rebuildTreeSoon();
      }
    });
    ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> this.invalidateConsoleCommandData());
    ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> this.invalidateConsoleCommandData());
  }

  private void initConsoleThread(final DedicatedServer server) {
    final ConsoleCommandView view = new ConsoleCommandView(server);
    this.consoleCommandView = view;
    final ServerConsole console = new ServerConsole(
      server,
      new MinecraftCommandCompleter(view, MinecraftServerAudiences.of(server)),
      new MinecraftCommandHighlighter(view, this.config().highlightColors()),
      new MinecraftConsoleParser(view)
    );
    this.console = console;
    final Thread consoleThread = new Thread(() -> {
      LOGGER.info("Initialized Better Fabric Console console thread.");
      console.run();
    }, "Console thread");
    consoleThread.setDaemon(true);
    consoleThread.setUncaughtExceptionHandler(new DefaultUncaughtExceptionHandler(LOGGER));
    consoleThread.start();
  }

  /**
   * Marks the console's command tree as possibly out of date, if the console is running. It is rebuilt lazily.
   */
  public void invalidateConsoleCommandTree() {
    final @Nullable ConsoleCommandView view = this.consoleCommandView;
    if (view != null) {
      view.invalidateTree();
    }
  }

  /**
   * Schedules a refresh of the player names, team names, and world spawn used for console suggestions, if the console
   * is running.
   */
  public void invalidateConsoleCommandData() {
    final @Nullable ConsoleCommandView view = this.consoleCommandView;
    if (view != null) {
      view.invalidateData();
    }
  }

  public Config config() {
    return BetterFabricConsolePreLaunch.instance().config();
  }

  public static BetterFabricConsole instance() {
    if (INSTANCE == null) {
      throw new IllegalStateException("Better Fabric Console has not yet been initialized!");
    }
    return INSTANCE;
  }
}
