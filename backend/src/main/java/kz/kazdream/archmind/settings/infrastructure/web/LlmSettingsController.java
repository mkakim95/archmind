package kz.kazdream.archmind.settings.infrastructure.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import kz.kazdream.archmind.settings.application.port.in.LlmSettingsUseCase;
import kz.kazdream.archmind.settings.domain.LlmConnectionTestResult;
import kz.kazdream.archmind.settings.domain.LlmModelList;
import kz.kazdream.archmind.settings.domain.LlmSettingsView;
import kz.kazdream.archmind.settings.infrastructure.security.SettingsWriteAuthorizer;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/settings/llm")
public class LlmSettingsController {

    static final String ADMIN_TOKEN_HEADER = "X-ArchMind-Settings-Token";

    private final LlmSettingsUseCase settings;
    private final SettingsWriteAuthorizer authorizer;

    public LlmSettingsController(
            LlmSettingsUseCase settings,
            SettingsWriteAuthorizer authorizer) {
        this.settings = settings;
        this.authorizer = authorizer;
    }

    @GetMapping
    LlmSettingsView view() {
        return settings.view();
    }

    @PutMapping
    LlmSettingsView save(
            @Valid @RequestBody SaveLlmSettingsRequest request,
            @RequestHeader(name = ADMIN_TOKEN_HEADER, required = false) String adminToken,
            HttpServletRequest servletRequest) {
        authorizer.authorize(servletRequest, adminToken);
        return settings.save(request.command());
    }

    @PostMapping("/test")
    LlmConnectionTestResult test(
            @Valid @RequestBody SaveLlmSettingsRequest request,
            @RequestHeader(name = ADMIN_TOKEN_HEADER, required = false) String adminToken,
            HttpServletRequest servletRequest) {
        authorizer.authorize(servletRequest, adminToken);
        return settings.test(request.command());
    }

    @PostMapping("/models")
    LlmModelList models(
            @Valid @RequestBody SaveLlmSettingsRequest request,
            @RequestHeader(name = ADMIN_TOKEN_HEADER, required = false) String adminToken,
            HttpServletRequest servletRequest) {
        authorizer.authorize(servletRequest, adminToken);
        return settings.discoverModels(request.command());
    }
}
