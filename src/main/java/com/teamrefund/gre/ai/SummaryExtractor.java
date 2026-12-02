package com.teamrefund.gre.ai;

final class SummaryExtractor {
  private static final String TARGET_KEY = "\"summary\"";

  private enum State {
    WAIT_KEY,
    WAIT_COLON,
    WAIT_VALUE_QUOTE,
    IN_VALUE,
    DONE
  }

  private State state = State.WAIT_KEY;
  private final StringBuilder keyBuffer = new StringBuilder();
  private final StringBuilder unicodeBuffer = new StringBuilder(5);
  private boolean escaping;

  String append(String chunk) {
    var out = new StringBuilder();
    for (int i = 0; state != State.DONE && i < chunk.length(); i++) {
      char ch = chunk.charAt(i);
      switch (state) {
        case WAIT_KEY -> {
          keyBuffer.append(ch);
          if (keyBuffer.length() > TARGET_KEY.length()) {
            keyBuffer.deleteCharAt(0);
          }
          if (keyBuffer.length() == TARGET_KEY.length()
              && keyBuffer.toString().equals(TARGET_KEY)) {
            state = State.WAIT_COLON;
            keyBuffer.setLength(0);
          }
        }
        case WAIT_COLON -> {
          if (ch == ':') {
            state = State.WAIT_VALUE_QUOTE;
          } else if (!Character.isWhitespace(ch)) {
            state = State.WAIT_KEY;
            keyBuffer.append(ch);
          }
        }
        case WAIT_VALUE_QUOTE -> {
          if (ch == '"') {
            state = State.IN_VALUE;
          } else if (!Character.isWhitespace(ch)) {
            state = State.DONE;
          }
        }
        case IN_VALUE -> consumeValueChar(ch, out);
        case DONE -> {}
      }
    }
    return out.toString();
  }

  private void consumeValueChar(char ch, StringBuilder out) {
    if (!unicodeBuffer.isEmpty()) {
      unicodeBuffer.append(ch);
      if (unicodeBuffer.length() == 5) {
        try {
          out.append((char) Integer.parseInt(unicodeBuffer.substring(1), 16));
        } catch (NumberFormatException ignored) {
          out.append('\\').append(unicodeBuffer);
        }
        unicodeBuffer.setLength(0);
      }
      return;
    }
    if (escaping) {
      escaping = false;
      if (ch == 'u') {
        unicodeBuffer.append(ch);
      } else {
        out.append(
            switch (ch) {
              case 'n' -> '\n';
              case 'r' -> '\r';
              case 't' -> '\t';
              case 'b' -> '\b';
              case 'f' -> '\f';
              default -> ch;
            });
      }
      return;
    }
    if (ch == '\\') {
      escaping = true;
    } else if (ch == '"') {
      state = State.DONE;
    } else {
      out.append(ch);
    }
  }
}
