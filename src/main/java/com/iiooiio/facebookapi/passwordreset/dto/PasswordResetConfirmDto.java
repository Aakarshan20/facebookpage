package com.iiooiio.facebookapi.passwordreset.dto;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Pattern;
import javax.validation.constraints.Size;

public class PasswordResetConfirmDto {

    @NotBlank(message = "Token 不可為空")
    private String token;

    @NotBlank(message = "新密碼不可為空")
    @Size(min = 8, max = 72, message = "密碼長度需 8~72 字元")
    @Pattern(
            regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[!@#$%^&*()_+\\-=\\[\\]{};':\"\\\\|,.<>/?]).+$",
            message = "密碼需包含大小寫字母、數字、特殊符號各至少一個"
    )
    private String newPassword;

    @NotBlank(message = "確認密碼不可為空")
    private String confirmPassword;

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token;
    }

    public String getNewPassword() {
        return newPassword;
    }

    public void setNewPassword(String newPassword) {
        this.newPassword = newPassword;
    }

    public String getConfirmPassword() {
        return confirmPassword;
    }

    public void setConfirmPassword(String confirmPassword) {
        this.confirmPassword = confirmPassword;
    }
}
