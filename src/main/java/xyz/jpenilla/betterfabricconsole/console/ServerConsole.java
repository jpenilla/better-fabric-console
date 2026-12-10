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

import io.papermc.pearl.console.ConsoleKeys;
import io.papermc.pearl.console.PearlConsole;
import io.papermc.pearl.console.log4j.PearlConsoleAppender;
import java.nio.file.Paths;
import net.minecraft.server.dedicated.DedicatedServer;
import org.jline.reader.Completer;
import org.jline.reader.Highlighter;
import org.jline.reader.LineReader;
import org.jline.reader.LineReaderBuilder;
import org.jline.reader.Parser;
import org.jspecify.annotations.NullMarked;
import xyz.jpenilla.betterfabricconsole.BetterFabricConsole;

/**
 * The server's console: runs each line entered as a command, unchanged, skipping empty lines.
 * {@code ^C} discards the line being typed, or on an empty line stops the server, as {@code ^D} on an
 * empty line does.
 */
@NullMarked
public final class ServerConsole {
  private static final String STOP_COMMAND = "stop";

  private final DedicatedServer server;
  private final PearlConsole console;

  public ServerConsole(
    final DedicatedServer server,
    final Completer completer,
    final Highlighter highlighter,
    final Parser parser
  ) {
    this.server = server;
    this.console = PearlConsole.builder()
      .logger(BetterFabricConsole.LOGGER)
      .commands(this::runCommand)
      .terminal(terminal -> terminal
        .reader(builder -> buildReader(builder, completer, highlighter, parser))
        .onInterrupt(line -> {
          if (line.isEmpty()) {
            this.stopServer();
          }
        })
        .onEndOfFile(this::stopServer))
      .build();
  }

  /**
   * Prints log output to this console, then reads commands until the server stops.
   */
  public void run() {
    PearlConsoleAppender.attach(this.console);
    this.console.run();
  }

  /**
   * Erases the prompt and stops running commands, before the server's shutdown log.
   */
  public void stopping() {
    this.console.stopping();
  }

  private void runCommand(final String line) {
    if (!line.isEmpty()) {
      this.server.handleConsoleInput(line);
    }
  }

  private void stopServer() {
    this.server.handleConsoleInput(STOP_COMMAND);
  }

  private static LineReader buildReader(
    final LineReaderBuilder builder,
    final Completer completer,
    final Highlighter highlighter,
    final Parser parser
  ) {
    final LineReader lineReader = builder
      .appName("Dedicated Server")
      .variable(LineReader.HISTORY_FILE, Paths.get(".console_history"))
      .completer(completer)
      .highlighter(highlighter)
      .parser(parser)
      .completionMatcher(new MinecraftCompletionMatcher())
      .option(LineReader.Option.INSERT_TAB, false)
      .option(LineReader.Option.DISABLE_EVENT_EXPANSION, true)
      .option(LineReader.Option.COMPLETE_IN_WORD, true)
      .build();

    ConsoleKeys.bindKeypad(lineReader);
    return lineReader;
  }
}
