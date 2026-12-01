package com.casms.notification.service;

import java.net.URI;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EmployeeActivationPortalTest {
    @Test void requiresHttpsByDefault() {
        assertTrue(EmployeeActivationEmailDispatcher.validPortal(URI.create("https://admin.example.com/activate-employee-account"), false));
        assertFalse(EmployeeActivationEmailDispatcher.validPortal(URI.create("http://localhost:15174/activate-employee-account"), false));
    }
    @Test void developmentExceptionOnlyAllowsExactLoopbackHosts() {
        assertTrue(EmployeeActivationEmailDispatcher.validPortal(URI.create("http://127.0.0.1:15174/activate-employee-account"), true));
        assertFalse(EmployeeActivationEmailDispatcher.validPortal(URI.create("http://localhost.evil.example/activate"), true));
        assertFalse(EmployeeActivationEmailDispatcher.validPortal(URI.create("http://192.168.1.2/activate"), true));
        assertFalse(EmployeeActivationEmailDispatcher.validPortal(URI.create("http://user@localhost/activate"), true));
        assertFalse(EmployeeActivationEmailDispatcher.validPortal(URI.create("https://admin.example.com/activate#token=x"), true));
    }
}
