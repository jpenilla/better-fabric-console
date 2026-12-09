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

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.permission.v1.PermissionContext;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Client-style {@link SuggestionContext} for the console, modeled on vanilla's {@code ClientSuggestionContext}.
 *
 * <p>Only serves immutable snapshots (taken on the server thread), so it is safe to use off the server thread. Anything
 * it doesn't have (server-only suggestions, objective names, unknown registries) is requested from the server thread,
 * like a client asks the server.</p>
 */
@NullMarked
public final class ConsoleClientSuggestionContext implements SuggestionContext {
  private final ConsoleCommandView view;
  private final PermissionSet permissions;
  private final PermissionContext permissionContext;
  private final Level level;
  private final Vec3 position;
  private final FeatureFlagSet enabledFeatures;
  private final HolderLookup.Provider holderLookups;
  private final Set<ResourceKey<Level>> levels;

  ConsoleClientSuggestionContext(
    final ConsoleCommandView view,
    final PermissionSet permissions,
    final PermissionContext permissionContext,
    final Level level,
    final Vec3 position,
    final FeatureFlagSet enabledFeatures,
    final HolderLookup.Provider holderLookups,
    final Set<ResourceKey<Level>> levels
  ) {
    this.view = view;
    this.permissions = permissions;
    this.permissionContext = permissionContext;
    this.level = level;
    this.position = position;
    this.enabledFeatures = enabledFeatures;
    this.holderLookups = holderLookups;
    this.levels = levels;
  }

  @Override
  public PermissionSet permissions() {
    return this.permissions;
  }

  @Override
  public PermissionContext getPermissionContext() {
    return this.permissionContext;
  }

  @Override
  public Collection<String> onlinePlayerNames() {
    return this.view.data().onlinePlayerNames();
  }

  @Override
  public Collection<String> allTeams() {
    return this.view.data().teams();
  }

  @Override
  public Stream<Identifier> availableSounds() {
    return BuiltInRegistries.SOUND_EVENT.stream().map(SoundEvent::location);
  }

  @Override
  public Stream<Identifier> availablePostEffects() {
    return Stream.empty();
  }

  @Override
  public @Nullable MinecraftServer server() {
    return null;
  }

  /**
   * The console source's level, matching {@link #position()}. Like a client's level, this is only for argument types
   * that need to know which level the input is for; it is not safe to read mutable world state from off-thread.
   */
  @Override
  public Level level() {
    return this.level;
  }

  @Override
  public Set<ResourceKey<Level>> levels() {
    return this.levels;
  }

  @Override
  public @Nullable Entity entity() {
    return null;
  }

  @Override
  public Vec3 position() {
    return this.position;
  }

  @Override
  public HolderLookup.Provider holderLookups() {
    return this.holderLookups;
  }

  @Override
  public FeatureFlagSet enabledFeatures() {
    return this.enabledFeatures;
  }

  @Override
  public CompletableFuture<Suggestions> suggestObjectiveNames(final CommandContext<?> context, final SuggestionsBuilder builder) {
    return this.customSuggestion(context);
  }

  @Override
  public <E> CompletableFuture<Suggestions> suggestRegistryElements(
    final CommandContext<?> context,
    final ResourceKey<? extends Registry<? extends E>> key,
    final ElementSuggestionType elements,
    final SuggestionsBuilder builder,
    final Predicate<E> filter
  ) {
    return this.holderLookups.lookup(key).map(registry -> {
      this.suggestRegistryElements(registry, elements, builder, filter);
      return builder.buildFuture();
    }).orElseGet(() -> this.customSuggestion(context));
  }

  @Override
  public CompletableFuture<Suggestions> customSuggestion(final CommandContext<?> context) {
    return this.view.requestServerSuggestions(context.getInput());
  }
}
