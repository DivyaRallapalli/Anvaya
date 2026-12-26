package com.anvaya.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
class CollectorShellController {
    @GetMapping({"/register", "/sign-in", "/workspace", "/pay"})
    String shell() { return "forward:/index.html"; }
}
