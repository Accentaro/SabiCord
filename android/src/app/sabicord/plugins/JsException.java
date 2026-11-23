package app.sabicord.plugins;

/** A JavaScript error, with its stack when the engine has one. Thrown by native code. */
public final class JsException extends RuntimeException {
    public JsException(String message) {
        super(message);
    }
}
