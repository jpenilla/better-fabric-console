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

import com.mojang.brigadier.Message;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import net.kyori.adventure.platform.modcommon.MinecraftServerAudiences;
import net.kyori.adventure.text.serializer.ansi.ANSIComponentSerializer;
import net.kyori.ansi.ColorLevel;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.commands.suggestions.SuggestionContext;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import org.jline.reader.Candidate;
import org.jline.reader.Completer;
import org.jline.reader.LineReader;
import org.jline.reader.ParsedLine;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import xyz.jpenilla.betterfabricconsole.BetterFabricConsole;
import xyz.jpenilla.betterfabricconsole.util.Util;

@NullMarked
public record MinecraftCommandCompleter(ConsoleCommandView view, MinecraftServerAudiences audiences) implements Completer {
  private static final ANSIComponentSerializer TOOLTIP_SERIALIZER = ANSIComponentSerializer.builder()
    .colorLevel(ColorLevel.compute())
    .build();
  private static final long COMPLETION_TIMEOUT_SECONDS = 5;

  @Override
  public void complete(final LineReader reader, final ParsedLine line, final List<Candidate> candidates) {
    final StringReader stringReader = Util.prepareStringReader(line.line());
    final SuggestionBox.@Nullable Result result = this.view.parse(stringReader);
    if (result == null) {
      return;
    }
    final ParseResults<SuggestionContext> results = result.parseResults();
    final @Nullable Suggestions suggestions = awaitSuggestions(result.computeSuggestions(line.cursor()));
    if (suggestions == null) {
      return;
    }

    final ParseContext parseContext = new ParseContext(line.line(), results.getContext().findSuggestionContext(line.cursor()).startPos);
    for (final Suggestion suggestion : suggestions.getList()) {
      final String suggestionText = suggestion.getText();
      if (suggestionText.isEmpty()) {
        continue;
      }

      candidates.add(this.toCandidate(suggestion, parseContext));
    }
  }

  /**
   * Most suggestions complete immediately from the console's snapshot; only those needing the server (server-only
   * suggestion providers, objectives) wait on the server thread.
   */
  private static @Nullable Suggestions awaitSuggestions(final CompletableFuture<Suggestions> future) {
    try {
      return future.get(COMPLETION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    } catch (final TimeoutException e) {
      future.cancel(false);
      BetterFabricConsole.LOGGER.warn("Timed out computing command completions after {} seconds", COMPLETION_TIMEOUT_SECONDS);
      return null;
    } catch (final InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    } catch (final ExecutionException e) {
      BetterFabricConsole.LOGGER.warn("Failed to compute command completions", e.getCause());
      return null;
    }
  }

  private Candidate toCandidate(final Suggestion suggestion, final ParseContext context) {
    return this.toCandidate(
      context.line.substring(context.suggestionStart, suggestion.getRange().getStart()) + suggestion.getText(),
      suggestion.getTooltip()
    );
  }

  private Candidate toCandidate(final String suggestionText, final Message descriptionMessage) {
    final @Nullable String description = Optional.ofNullable(descriptionMessage)
      .map(tooltip -> {
        final Component tooltipComponent = ComponentUtils.fromMessage(tooltip);
        return tooltipComponent.equals(Component.empty()) ? null : this.audiences.asAdventure(tooltipComponent);
      })
      .map(adventure -> TOOLTIP_SERIALIZER.serialize(adventure))
      .orElse(null);
    //noinspection SpellCheckingInspection
    return new MinecraftCandidate(
      suggestionText,
      suggestionText,
      null,
      description,
      null,
      null,
      /*
      in an ideal world, this would sometimes be true if the suggestion represented the final possible value for a word.
      Like for `/execute alig`, pressing enter on align would add a trailing space if this value was true. But not all
      suggestions should add spaces after, like `/execute as @`, accepting any suggestion here would be valid, but its also
      valid to have a `[` following the selector
       */
      false
    );
  }

  private record ParseContext(String line, int suggestionStart) {
  }

  public static final class MinecraftCandidate extends Candidate {
    public MinecraftCandidate(
      final String value,
      final String display,
      final @Nullable String group,
      final @Nullable String description,
      final @Nullable String suffix,
      final @Nullable String key,
      final boolean complete
    ) {
      super(value, display, group, description, suffix, key, complete);
    }
  }
}
