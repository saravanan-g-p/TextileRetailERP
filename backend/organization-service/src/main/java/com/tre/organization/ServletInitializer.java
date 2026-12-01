package com.tre.organization;

import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.support.SpringBootServletInitializer;

/** Allows deployment of the WAR to an external Tomcat 11 (Option B, DEC-T11). */
public class ServletInitializer extends SpringBootServletInitializer {
    @Override
    protected SpringApplicationBuilder configure(SpringApplicationBuilder application) {
        return application.sources(OrganizationServiceApplication.class);
    }
}
