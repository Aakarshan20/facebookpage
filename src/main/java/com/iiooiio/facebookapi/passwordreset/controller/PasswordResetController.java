package com.iiooiio.facebookapi.passwordreset.controller;

import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.iiooiio.facebookapi.passwordreset.dto.ApiResponse;
import com.iiooiio.facebookapi.passwordreset.dto.PasswordResetConfirmDto;
import com.iiooiio.facebookapi.passwordreset.dto.PasswordResetRequestDto;
import com.iiooiio.facebookapi.passwordreset.service.ClientIpResolver;
import com.iiooiio.facebookapi.passwordreset.service.PasswordResetService;

@RestController
@RequestMapping("/api/auth/password")
public class PasswordResetController {

    private final PasswordResetService passwordResetService;
    private final ClientIpResolver clientIpResolver;

    public PasswordResetController(PasswordResetService passwordResetService, ClientIpResolver clientIpResolver) {
        this.passwordResetService = passwordResetService;
        this.clientIpResolver = clientIpResolver;
    }

    @PostMapping("/reset-request")
    public ResponseEntity<ApiResponse<Void>> requestReset(
            @Valid @RequestBody PasswordResetRequestDto dto,
            HttpServletRequest request) {
        passwordResetService.requestReset(dto.getEmail(), clientIpResolver.resolve(request));
        return ResponseEntity.ok(
                ApiResponse.ok("若該 Email 已註冊，重設密碼連結已寄送至您的信箱"));
    }

    @PostMapping("/reset")
    public ResponseEntity<ApiResponse<Void>> confirmReset(
            @Valid @RequestBody PasswordResetConfirmDto dto,
            HttpServletRequest request) {
        passwordResetService.confirmReset(
                dto.getToken(), dto.getNewPassword(), dto.getConfirmPassword(),
                clientIpResolver.resolve(request));
        return ResponseEntity.ok(
                ApiResponse.ok("密碼重設成功，請使用新密碼登入"));
    }
}
