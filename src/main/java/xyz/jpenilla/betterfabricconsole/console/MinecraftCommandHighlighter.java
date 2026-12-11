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

import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.context.ParsedCommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import java.util.regex.Pattern;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.commands.suggestions.SuggestionContext;
import org.jline.reader.Highlighter;
import org.jline.reader.LineReader;
import org.jline.utils.AttributedString;
import org.jline.utils.AttributedStringBuilder;
import org.jline.utils.AttributedStyle;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import xyz.jpenilla.betterfabricconsole.configuration.Config;
import xyz.jpenilla.betterfabricconsole.util.Util;

@NullMarked
public final class MinecraftCommandHighlighter implements Highlighter {
  private final ConsoleCommandView view;
  private final Config.StyleColor[] colors;
  /*
   * jline re-highlights the buffer on every redisplay, which includes every time a log line is printed above the
   * prompt. Cache the last result so unchanged input isn't re-parsed each time.
   * Keyed on the console's command tree as well, since it is replaced when the tree changes.
   */
  private volatile @Nullable CachedHighlight cache;

  public MinecraftCommandHighlighter(final ConsoleCommandView view, final Config.StyleColor[] colors) {
    this.view = view;
    this.colors = colors;
  }

  @Override
  public AttributedString highlight(final LineReader reader, final String buffer) {
    if (buffer.isEmpty()) {
      // The prompt is redrawn for every log line; don't let that trigger a lazy tree rebuild when nothing is typed.
      return AttributedString.EMPTY;
    }
    final ConsoleCommandView.@Nullable Tree tree = this.view.tree();
    if (tree == null) {
      // Server still starting
      return new AttributedString(buffer);
    }
    final @Nullable CachedHighlight cached = this.cache;
    if (cached != null && cached.tree() == tree && cached.buffer().equals(buffer)) {
      return cached.highlighted();
    }

    final SuggestionBox.Result result = tree.parse(Util.prepareStringReader(buffer));
    final AttributedString highlighted = this.highlight(buffer, result.parseResults());
    this.cache = new CachedHighlight(buffer, tree, highlighted);
    return highlighted;
  }

  private AttributedString highlight(final String buffer, final ParseResults<SuggestionContext> results) {
    final AttributedStringBuilder builder = new AttributedStringBuilder();
    int pos = 0;
    if (buffer.startsWith("/")) {
      builder.append("/", AttributedStyle.DEFAULT);
      pos = 1;
    }

    int colorIndex = -1;
    for (final ParsedCommandNode<SuggestionContext> node : results.getContext().getLastChild().getNodes()) {
      if (node.getRange().getStart() >= buffer.length()) {
        break;
      }

      final int start = node.getRange().getStart();
      final int end = Math.min(node.getRange().getEnd(), buffer.length());
      if (node.getNode() instanceof LiteralCommandNode) {
        builder.append(buffer.substring(pos, start), AttributedStyle.DEFAULT);
        builder.append(buffer.substring(start, end), AttributedStyle.DEFAULT);
      } else {
        if (++colorIndex >= this.colors.length) {
          colorIndex = 0;
        }
        builder.append(buffer.substring(pos, start), AttributedStyle.DEFAULT);
        builder.append(buffer.substring(start, end), AttributedStyle.DEFAULT.foreground(this.colors[colorIndex].index()));
      }
      pos = end;
    }

    if (pos < buffer.length()) {
      builder.append(buffer.substring(pos), AttributedStyle.DEFAULT.foreground(AttributedStyle.RED));
    }

    return builder.toAttributedString();
  }

  @Override
  public void setErrorPattern(final Pattern errorPattern) {
  }

  @Override
  public void setErrorIndex(final int errorIndex) {
  }

  private record CachedHighlight(String buffer, ConsoleCommandView.Tree tree, AttributedString highlighted) {
  }
}
