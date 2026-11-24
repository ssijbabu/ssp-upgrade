package io.ssp.template;

/**
 * A template could not be rendered. The message is written for the person who wrote the template
 * and is stable between reconciles (it never contains costs spent or timings), because controllers
 * put it in status conditions.
 */
public class TemplateException extends RuntimeException {

  public TemplateException(String message) {
    super(message);
  }

  public TemplateException(String message, Throwable cause) {
    super(message, cause);
  }

  /** Shortens a template fragment for messages. */
  static String fragment(String s) {
    String one = s.replaceAll("\\s+", " ").trim();
    return one.length() <= 120 ? one : one.substring(0, 117) + "...";
  }
}
