package com.iiooiio.facebookapi.passwordreset.dto;

import javax.validation.constraints.Email;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

public class PasswordResetRequestDto {

    @NotBlank(message = "Email 不可為空")
    @Email(message = "Email 格式錯誤")
    @Size(max = 254, message = "Email 長度不可超過 254 字元")
    private String email;

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }
}
