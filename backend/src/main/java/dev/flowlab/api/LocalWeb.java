package dev.flowlab.api;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import java.io.IOException;
import java.util.*;

@Controller
class StudioPages {
    @GetMapping({"/","/workflows","/workflows/{id}","/runs","/runs/{id}"})
    String studio() { return "forward:/index.html"; }
}

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class LocalWeb extends OncePerRequestFilter {
    protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
            throws ServletException,IOException {
        String host = request.getHeader("Host");
        String origin = request.getHeader("Origin");
        boolean allowedHost = host!=null && host.matches("(?i)(localhost|127\\.0\\.0\\.1|\\[::1\\])(:[0-9]+)?");
        boolean write = !Set.of("GET","HEAD","OPTIONS").contains(request.getMethod());
        if (!allowedHost || write && origin!=null && !origin.equalsIgnoreCase(request.getScheme()+"://"+host)) {
            response.setStatus(403);
            response.setContentType("application/json");
            response.getWriter().write("{\"code\":\"FORBIDDEN\",\"message\":\"Local origin required.\",\"issues\":[]}");
            return;
        }
        chain.doFilter(request,response);
    }
}

@RestControllerAdvice
class ApiErrors {
    @ExceptionHandler(Problem.class)
    ResponseEntity<?> problem(Problem error) {
        return ResponseEntity.status(error.status).body(Map.of("code",error.code,"message",error.getMessage(),"issues",error.issues));
    }
    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class})
    ResponseEntity<?> malformed(Exception e) { return problem(new Problem(400,"MALFORMED_REQUEST","Invalid route or revision parameter.")); }
    @ExceptionHandler(org.springframework.dao.DataAccessException.class)
    ResponseEntity<?> storage(Exception e) { return problem(new Problem(500,"INTERNAL_ERROR","Storage request failed. Retry the request.")); }
}
