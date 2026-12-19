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
package xyz.jpenilla.betterfabricconsole.console;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.RootCommandNode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import xyz.jpenilla.betterfabricconsole.BetterFabricConsole;
import xyz.jpenilla.betterfabricconsole.mixin.CommandBoxAccessor;

/**
 * The console's view of the command tree, treating the console like a local client.
 *
 * <p>On the server thread, the full tree is filtered for the console (running command requirements once) and converted
 * the same way as the tree sent to players, so server-only suggestion providers become requests back to the server.
 * The console thread then parses, highlights, and completes against that immutable snapshot, only going back to the
 * server thread for suggestions that need it, like a client does.</p>
 *
 * <p>Like a client, the tree and the data used for suggestions (players, teams, levels, world spawn) are synced
 * separately. The tree is rebuilt lazily, the next time the console uses it after it may have changed
 * ({@link #invalidateTree()}), since that can happen often (commands being sent to players). The data is refreshed soon
 * after players, teams, levels, or the world spawn change ({@link #invalidateData()}), since completion reads it right
 * away.</p>
 */
@NullMarked
public final class ConsoleCommandView {
  private static final ClientboundCommandsPacket.NodeInspector<SuggestionContext> NODE_INSPECTOR = new ClientboundCommandsPacket.NodeInspector<>() {
    @Override
    public boolean isExecutable(final CommandNode<? extends SuggestionContext> node) {
      return node.getCommand() != null;
    }

    @Override
    public boolean isRestricted(final CommandNode<? extends SuggestionContext> node) {
      // Only used by clients to decide whether a command needs permissions/signing; not applicable to the console.
      return false;
    }
  };

  private final MinecraftServer server;
  private final AtomicBoolean treeRebuildScheduled = new AtomicBoolean();
  private final AtomicBoolean dataRefreshScheduled = new AtomicBoolean();
  private volatile boolean treeStale;
  private volatile @Nullable Tree tree;
  private volatile @Nullable Data data;

  public ConsoleCommandView(final MinecraftServer server) {
    this.server = server;
  }

  /**
   * Gets the current tree. If it has been invalidated, a rebuild is scheduled and the stale tree is returned until the
   * rebuild completes, like a client keeps using its tree until the new one arrives.
   *
   * @return tree, or {@code null} if it hasn't been built yet (server still starting)
   */
  public @Nullable Tree tree() {
    if (this.treeStale) {
      this.rebuildTreeSoon();
    }
    return this.tree;
  }

  Data data() {
    // Always set before the first tree is built, and the context reading it only exists once there is a tree.
    return Objects.requireNonNull(this.data, "data");
  }

  /**
   * Parses console input against the current tree. Safe to call from any thread.
   *
   * @param reader input reader
   * @return parse result, or {@code null} if no tree is available yet
   */
  public SuggestionBox.@Nullable Result parse(final StringReader reader) {
    final Tree tree = this.tree();
    return tree == null ? null : tree.parse(reader);
  }

  /**
   * Marks the tree as possibly out of date. It is rebuilt the next time the console uses it, so changes that happen
   * while nobody is using the console cost nothing.
   */
  public void invalidateTree() {
    this.treeStale = true;
  }

  /**
   * Schedules a rebuild of the tree on the server thread. Multiple calls before it runs are coalesced.
   */
  private void rebuildTreeSoon() {
    this.scheduleOnce(this.treeRebuildScheduled, this::rebuildTree);
  }

  /**
   * Schedules a refresh of player names, team names, levels, and world spawn on the server thread. Multiple calls
   * before it runs are coalesced.
   */
  public void invalidateData() {
    this.scheduleOnce(this.dataRefreshScheduled, this::refreshData);
  }

  private void scheduleOnce(final AtomicBoolean scheduled, final Runnable task) {
    if (scheduled.compareAndSet(false, true)) {
      // schedule rather than execute, so this is always deferred (and coalesced) even when called on the server thread
      this.server.schedule(this.server.wrapRunnable(() -> {
        scheduled.set(false);
        task.run();
      }));
    }
  }

  /**
   * Builds the tree and data. Server thread only.
   */
  public void build() {
    this.refreshData();
    this.rebuildTree();
  }

  private void rebuildTree() {
    final long start = System.nanoTime();
    final ConsoleSuggestionContext serverContext = ConsoleSuggestionContext.create(this.server);
    if (serverContext == null) {
      return; // stays stale, so it is retried on next use
    }
    // Cleared before building, so an invalidation during the rebuild marks the new tree stale again.
    this.treeStale = false;
    if (this.data == null) {
      this.refreshData();
    }

    @SuppressWarnings("unchecked")
    final CommandDispatcher<SuggestionContext> fullTree =
      (CommandDispatcher<SuggestionContext>) ((CommandBoxAccessor) this.server.getCommands().suggestionBox()).betterFabricConsole$dispatcher();
    final RootCommandNode<SuggestionContext> root = new RootCommandNode<>();
    final Map<CommandNode<SuggestionContext>, CommandNode<SuggestionContext>> converted = new HashMap<>();
    converted.put(fullTree.getRoot(), root);
    fillUsableCommands(fullTree.getRoot(), root, serverContext, converted);
    final SuggestionBox box = SuggestionBox.fromPacket(new ClientboundCommandsPacket(root, NODE_INSPECTOR));

    final ConsoleClientSuggestionContext clientContext = new ConsoleClientSuggestionContext(
      this,
      serverContext.permissions(),
      serverContext.getPermissionContext(),
      serverContext.enabledFeatures(),
      serverContext.holderLookups()
    );
    this.tree = new Tree(box, clientContext);
    BetterFabricConsole.LOGGER.debug("Rebuilt console command tree in {}ms", (System.nanoTime() - start) / 1_000_000.0);
  }

  private void refreshData() {
    final CommandSourceStack source = this.server.createCommandSourceStack();
    if (source == null) {
      return;
    }
    this.data = new Data(
      List.of(this.server.getPlayerNames()),
      List.copyOf(this.server.getScoreboard().getTeamNames()),
      Set.copyOf(this.server.levelKeys()),
      source.getLevel(),
      source.getPosition()
    );
    BetterFabricConsole.LOGGER.debug("Refreshed console command data");
  }

  /**
   * Computes suggestions that need the server, on the server thread, like vanilla does for a client's request.
   *
   * @param input input up to the cursor
   * @return suggestions future
   */
  CompletableFuture<Suggestions> requestServerSuggestions(final String input) {
    return this.server.submit(() -> {
      final StringReader reader = new StringReader(input);
      if (reader.canRead() && reader.peek() == '/') {
        reader.skip();
      }
      final SuggestionBox.Result result = ConsoleSuggestionContext.parse(this.server, reader);
      return result == null ? Suggestions.empty() : result.computeSuggestions();
    }).thenCompose(Function.identity());
  }

  private static <S> void fillUsableCommands(
    final CommandNode<S> source,
    final CommandNode<S> target,
    final S filter,
    final Map<CommandNode<S>, CommandNode<S>> converted
  ) {
    for (final CommandNode<S> child : source.getChildren()) {
      if (!child.canUse(filter)) {
        continue;
      }
      final ArgumentBuilder<S, ?> builder = child.createBuilder();
      if (builder.getRedirect() != null) {
        builder.redirect(converted.get(builder.getRedirect()));
      }
      final CommandNode<S> node = builder.build();
      converted.put(child, node);
      target.addChild(node);
      if (!child.getChildren().isEmpty()) {
        fillUsableCommands(child, node, filter, converted);
      }
    }
  }

  /**
   * An immutable, client-style view of the command tree.
   *
   * @param box     client-style suggestion box
   * @param context client-style context
   */
  public record Tree(SuggestionBox box, ConsoleClientSuggestionContext context) {
    public SuggestionBox.Result parse(final StringReader reader) {
      return this.box.parse(reader, this.context);
    }
  }

  /**
   * Data synced separately from the tree, like it is for clients.
   *
   * @param onlinePlayerNames online player names
   * @param teams             team names
   * @param levels            level keys
   * @param level             the console source's level (the world spawn's level)
   * @param position          the console source's position (the world spawn)
   */
  record Data(
    List<String> onlinePlayerNames,
    List<String> teams,
    Set<ResourceKey<Level>> levels,
    Level level,
    Vec3 position
  ) {
  }
}
