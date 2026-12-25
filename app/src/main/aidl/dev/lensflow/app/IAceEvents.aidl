package dev.lensflow.app;
oneway interface IAceEvents {
    void ready(String fingerprint);
    void failed(String reason);
}
