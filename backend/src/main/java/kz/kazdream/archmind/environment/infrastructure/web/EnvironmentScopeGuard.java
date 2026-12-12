package kz.kazdream.archmind.environment.infrastructure.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** A scoped URL must never silently fall through to a repository-wide controller. */
@Configuration(proxyBeanMethods = false)
public class EnvironmentScopeGuard implements WebMvcConfigurer, HandlerInterceptor {
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        boolean scoped = path.startsWith("/api/environments/");
        // Existing impact path expansion has its own repository-wide revision contract.
        boolean paths = path.startsWith("/api/impact/resources/") && path.endsWith("/paths");
        if (request.getParameter("environment") != null || request.getParameter("revision") != null
                && ((!scoped && !paths) || request.getParameterValues("revision").length != 1
                    || scoped && !"GET".equals(request.getMethod()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a single environment scope");
        }
        return true;
    }
}
