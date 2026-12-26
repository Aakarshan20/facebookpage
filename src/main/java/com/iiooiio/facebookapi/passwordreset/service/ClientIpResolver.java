package com.iiooiio.facebookapi.passwordreset.service;

import javax.servlet.http.HttpServletRequest;

import org.springframework.stereotype.Component;

@Component
public class ClientIpResolver {

    public String resolve(HttpServletRequest request) {
        // 本次不做 trusted proxy，一律使用 request.getRemoteAddr()
        return request.getRemoteAddr();
    }
}
