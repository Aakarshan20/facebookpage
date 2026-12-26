package com.iiooiio.facebookapi.passwordreset.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.iiooiio.facebookapi.passwordreset.dto.PasswordResetConfirmDto;
import com.iiooiio.facebookapi.passwordreset.dto.PasswordResetRequestDto;
import com.iiooiio.facebookapi.passwordreset.exception.InvalidTokenException;
import com.iiooiio.facebookapi.passwordreset.exception.PasswordMismatchException;
import com.iiooiio.facebookapi.passwordreset.exception.RateLimitExceededException;
import com.iiooiio.facebookapi.passwordreset.exception.GlobalExceptionHandler;
import com.iiooiio.facebookapi.passwordreset.service.ClientIpResolver;
import com.iiooiio.facebookapi.passwordreset.service.PasswordResetService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import javax.servlet.http.HttpServletRequest;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

@WebMvcTest(controllers = PasswordResetController.class)
@Import(GlobalExceptionHandler.class)
public class PasswordResetControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private PasswordResetService passwordResetService;

    @MockBean
    private ClientIpResolver clientIpResolver;

    private static final String BASE = "/api/auth/password";

    @BeforeEach
    void setUpIp() {
        when(clientIpResolver.resolve(any())).thenReturn("1.2.3.4");
    }

    @Test
    public void requestResetWithValidEmailReturns200() throws Exception {
        when(clientIpResolver.resolve(any(HttpServletRequest.class))).thenReturn("1.2.3.4");
        PasswordResetRequestDto dto = new PasswordResetRequestDto();
        dto.setEmail("test@example.com");

        mockMvc.perform(post(BASE + "/reset-request")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.message").value("若該 Email 已註冊，重設密碼連結已寄送至您的信箱"));

        verify(passwordResetService).requestReset(eq("test@example.com"), eq("1.2.3.4"));
    }

    @Test
    public void requestResetWithInvalidEmailReturns400() throws Exception {
        PasswordResetRequestDto dto = new PasswordResetRequestDto();
        dto.setEmail("not-an-email");

        mockMvc.perform(post(BASE + "/reset-request")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.email").exists());
    }

    @Test
    public void confirmResetValidReturns200() throws Exception {
        when(clientIpResolver.resolve(any(HttpServletRequest.class))).thenReturn("1.2.3.4");
        PasswordResetConfirmDto dto = new PasswordResetConfirmDto();
        dto.setToken("rawToken");
        dto.setNewPassword("NewPass123!");
        dto.setConfirmPassword("NewPass123!");

        mockMvc.perform(post(BASE + "/reset")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(passwordResetService).confirmReset(eq("rawToken"), eq("NewPass123!"), eq("NewPass123!"), eq("1.2.3.4"));
    }

    @Test
    public void confirmResetInvalidTokenReturns410() throws Exception {
        doThrow(new InvalidTokenException()).when(passwordResetService)
                .confirmReset(anyString(), anyString(), anyString(), anyString());

        PasswordResetConfirmDto dto = new PasswordResetConfirmDto();
        dto.setToken("rawToken");
        dto.setNewPassword("NewPass123!");
        dto.setConfirmPassword("NewPass123!");

        mockMvc.perform(post(BASE + "/reset")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.message").value("重設連結無效或已過期，請重新申請"));
    }

    @Test
    public void confirmResetRateLimitedReturns429WithRetryAfter() throws Exception {
        doThrow(new RateLimitExceededException(60)).when(passwordResetService)
                .confirmReset(anyString(), anyString(), anyString(), anyString());

        PasswordResetConfirmDto dto = new PasswordResetConfirmDto();
        dto.setToken("rawToken");
        dto.setNewPassword("NewPass123!");
        dto.setConfirmPassword("NewPass123!");

        mockMvc.perform(post(BASE + "/reset")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"));
    }

    @Test
    public void confirmResetPasswordMismatchReturns400() throws Exception {
        doThrow(new PasswordMismatchException()).when(passwordResetService)
                .confirmReset(anyString(), anyString(), anyString(), anyString());

        PasswordResetConfirmDto dto = new PasswordResetConfirmDto();
        dto.setToken("rawToken");
        dto.setNewPassword("NewPass123!");
        dto.setConfirmPassword("Different1!");

        mockMvc.perform(post(BASE + "/reset")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.confirmPassword").exists());
    }

    @Test
    public void confirmResetMissingFieldsReturns400() throws Exception {
        PasswordResetConfirmDto dto = new PasswordResetConfirmDto(); // 全部空
        mockMvc.perform(post(BASE + "/reset")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.token").exists())
                .andExpect(jsonPath("$.errors.newPassword").exists())
                .andExpect(jsonPath("$.errors.confirmPassword").exists());
    }

    @Test
    public void confirmResetWeakPasswordReturns400() throws Exception {
        PasswordResetConfirmDto dto = new PasswordResetConfirmDto();
        dto.setToken("rawToken");
        dto.setNewPassword("short"); // 不符合強度
        dto.setConfirmPassword("short");

        mockMvc.perform(post(BASE + "/reset")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(dto)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.newPassword").exists());
    }
}
