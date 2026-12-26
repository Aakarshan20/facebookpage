package com.iiooiio.facebookapi.passwordreset.exception;

public class InvalidTokenException extends RuntimeException {

    public InvalidTokenException() {
        super("重設連結無效或已過期，請重新申請");
    }
}
