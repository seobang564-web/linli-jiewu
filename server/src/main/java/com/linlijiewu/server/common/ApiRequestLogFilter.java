package com.linlijiewu.server.common;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/** 仅记录写请求和失败请求，使用路由模板，避免记录文件编号、查询参数及消息正文。 */
@Component
public class ApiRequestLogFilter extends OncePerRequestFilter {
    private static final Logger LOG = LoggerFactory.getLogger(ApiRequestLogFilter.class);

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long start = System.nanoTime();
        chain.doFilter(request, response);
        int status = response.getStatus();
        if (status < 400 && ("GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod()))) {
            return;
        }
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        LOG.info("api method={} route={} status={} durationMs={}", request.getMethod(),
                pattern == null ? "unmapped" : pattern, status, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
    }
}
