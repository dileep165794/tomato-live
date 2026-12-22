package com.tomatolive.common;

import io.swagger.v3.oas.annotations.Hidden;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The bare address opens the API documentation. The Location header is set by hand as a relative path, so the
 * browser keeps whatever scheme and host it used. A redirect built by the server would depend on the hosting
 * proxy's forwarded headers, and springdoc's own /docs redirect ignores them.
 */
@Hidden
@RestController
public class HomeController {
    @GetMapping("/")
    ResponseEntity<Void> home() {
        return redirect("/docs");
    }

    @GetMapping("/docs")
    ResponseEntity<Void> docs() {
        return redirect("/swagger-ui/index.html");
    }

    private static ResponseEntity<Void> redirect(String path) {
        return ResponseEntity.status(HttpStatus.FOUND).header(HttpHeaders.LOCATION, path).build();
    }
}
