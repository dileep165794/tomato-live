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
}
