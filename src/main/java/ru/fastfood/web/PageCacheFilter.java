package ru.fastfood.web;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Set;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

@Component
class PageCacheFilter extends OncePerRequestFilter {
    private static final Set<String> PAGES = Set.of("/purchasing", "/inventory", "/orders", "/analytics");

    private final PageCache cache;
    private final Clock clock;

    PageCacheFilter(PageCache cache, Clock clock) {
        this.cache = cache;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        // юзеры с сессией получают страницу напрямую, там могут быть сообщения после формы
        String page = cacheablePage(request, path);
        if (page == null) {
            chain.doFilter(request, response);
            return;
        }

        response.setHeader("Cache-Control", "no-store");
        String key = cache.key(page);
        if (key == null) {
            chain.doFilter(request, response);
            return;
        }

        String html = cache.get(key);
        if (html != null) {
            response.setContentType("text/html;charset=UTF-8");
            response.getWriter().write(html);
            return;
        }

        var rendered = new ContentCachingResponseWrapper(response);
        chain.doFilter(request, rendered);
        if (rendered.getStatus() == 200 && rendered.getContentType() != null
                && rendered.getContentType().startsWith("text/html") && request.getSession(false) == null) {
            cache.put(key, new String(rendered.getContentAsByteArray(), StandardCharsets.UTF_8));
        }
        rendered.copyBodyToResponse();
    }

    private String cacheablePage(HttpServletRequest request, String path) {
        if (!request.getMethod().equals("GET") || !PAGES.contains(path) || request.getSession(false) != null
                || request.getUserPrincipal() != null || request.getHeader("Authorization") != null) {
            return null;
        }

        String query = request.getQueryString();
        String today = LocalDate.now(clock).toString();
        if (query == null) {
            return path + ":" + today;
        }
        if (path.equals("/analytics") && query.matches("from=\\d{4}-\\d{2}-\\d{2}&to=\\d{4}-\\d{2}-\\d{2}")) {
            return path + ":" + today + ":" + query;
        }
        return null;
    }
}
