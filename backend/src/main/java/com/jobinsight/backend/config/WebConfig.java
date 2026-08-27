package com.jobinsight.backend.config;

import com.jobinsight.backend.security.AuthInterceptor;
import com.jobinsight.backend.security.RoleAuthorizationInterceptor;
import com.jobinsight.backend.web.OperationLogInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.Path;
import java.nio.file.Paths;

@Configuration
public class WebConfig implements WebMvcConfigurer {
    private final AuthInterceptor authInterceptor;
    private final RoleAuthorizationInterceptor roleAuthorizationInterceptor;
    private final OperationLogInterceptor operationLogInterceptor;
    private final AppProperties appProperties;

    public WebConfig(AuthInterceptor authInterceptor,
                     RoleAuthorizationInterceptor roleAuthorizationInterceptor,
                     OperationLogInterceptor operationLogInterceptor,
                     AppProperties appProperties) {
        this.authInterceptor = authInterceptor;
        this.roleAuthorizationInterceptor = roleAuthorizationInterceptor;
        this.operationLogInterceptor = operationLogInterceptor;
        this.appProperties = appProperties;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/api/**")
                .excludePathPatterns(
                        "/api/auth/login",
                        "/api/auth/register",
                        "/api/auth/forgot-password",
                        "/api/auth/reset-password"
                );
        registry.addInterceptor(roleAuthorizationInterceptor)
                .addPathPatterns("/api/**")
                .excludePathPatterns("/api/auth/login");
        registry.addInterceptor(operationLogInterceptor)
                .addPathPatterns("/api/**")
                .excludePathPatterns("/api/auth/login");
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOriginPatterns("http://localhost:*", "http://127.0.0.1:*")
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true);
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        Path avatarDir = Paths.get(appProperties.getUpload().getAvatarDir()).toAbsolutePath().normalize();
        String location = avatarDir.toUri().toString();
        if (!location.endsWith("/")) {
            location = location + "/";
        }
        registry.addResourceHandler("/uploads/avatars/**")
                .addResourceLocations(location);
    }
}
