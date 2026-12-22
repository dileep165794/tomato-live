package com.tomatolive.common;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** The bare address opens the API documentation. */
@Hidden
@Controller
public class HomeController {
    @GetMapping("/")
    String home() {
        return "redirect:/docs";
    }

    /** Handled here, not by springdoc, because its own redirect ignores the proxy's X-Forwarded headers. */
    @GetMapping("/docs")
    String docs() {
        return "redirect:/swagger-ui/index.html";
    }
}
