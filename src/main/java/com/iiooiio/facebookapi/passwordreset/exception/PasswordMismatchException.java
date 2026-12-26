package com.iiooiio.facebookapi.passwordreset.exception;

public class PasswordMismatchException extends RuntimeException {

    public PasswordMismatchException() {
        super("兩次輸入的密碼不一致");
    }
}
