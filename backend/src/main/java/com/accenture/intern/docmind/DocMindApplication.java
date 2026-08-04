package com.accenture.intern.docmind;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@EnableAsync
public class DocMindApplication {

    public static void main(String[] args) {
        // Force Netty (used by Spring Data Redis) to use Google DNS (8.8.8.8).
        // This permanently fixes the io.netty.resolver.dns.DnsNameResolverTimeoutException
        // that happens when Netty mistakenly tries to use dead network adapters (e.g. 10.x.x.x) on Windows.
        System.setProperty("io.netty.resolver.dns.defaultDnsServerAddress", "8.8.8.8");
        
        System.out.println("DocMind Application Started ........................");
        SpringApplication.run(DocMindApplication.class, args);
    }

}
