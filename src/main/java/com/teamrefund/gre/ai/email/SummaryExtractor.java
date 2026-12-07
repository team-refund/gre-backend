package com.teamrefund.gre.ai.email;

/** 스트리밍 JSON에서 개정 요약을 추출합니다. */
public final class SummaryExtractor {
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
  private final StringBuilder unicodeBuffer = new StringBuilder(4);
  private boolean escaping;
  private int unicodeRemaining;

  public String append(String chunk) {
    if (state == State.DONE) {
      return "";
    }
    var out = new StringBuilder();
    for (int i = 0; i < chunk.length(); i++) {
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
        case IN_VALUE -> {
          if (unicodeRemaining > 0) {
            unicodeBuffer.append(ch);
            unicodeRemaining--;
            if (unicodeRemaining == 0) {
              try {
                out.append((char) Integer.parseInt(unicodeBuffer.toString(), 16));
              } catch (NumberFormatException ignored) {
                out.append("\\u").append(unicodeBuffer);
              }
              unicodeBuffer.setLength(0);
            }
          } else if (escaping) {
            escaping = false;
            switch (ch) {
              case 'n' -> out.append('\n');
              case 'r' -> out.append('\r');
              case 't' -> out.append('\t');
              case 'b' -> out.append('\b');
              case 'f' -> out.append('\f');
              case '"', '\\', '/' -> out.append(ch);
              case 'u' -> {
                unicodeRemaining = 4;
                unicodeBuffer.setLength(0);
              }
              default -> out.append(ch);
            }
          } else if (ch == '\\') {
            escaping = true;
          } else if (ch == '"') {
            state = State.DONE;
          } else {
            out.append(ch);
          }
        }
        case DONE -> {
          return out.toString();
        }
      }
    }
    return out.toString();
  }
}
