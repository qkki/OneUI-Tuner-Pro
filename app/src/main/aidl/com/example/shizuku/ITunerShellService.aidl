package com.example.shizuku;

interface ITunerShellService {
    void destroy() = 16777114;
    String exec(String command) = 1;
}
