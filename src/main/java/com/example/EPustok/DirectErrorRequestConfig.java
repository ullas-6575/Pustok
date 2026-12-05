package com.example.EPustok;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * /error shows failures that happened elsewhere. Someone who opens it directly has no failure to see, and Spring Boot
 * would answer 500. That request is answered with 404 "Page not found" instead. Real error dispatches, and any request
 * that carries a status, are left alone.
 */
@Configuration
class DirectErrorRequestConfig implements WebMvcConfigurer {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                if (request.getDispatcherType() == DispatcherType.REQUEST
                        && request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE) == null) {
                    request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, HttpServletResponse.SC_NOT_FOUND);
                }
                return true;
            }
        }).addPathPatterns("/error");
    }
}
