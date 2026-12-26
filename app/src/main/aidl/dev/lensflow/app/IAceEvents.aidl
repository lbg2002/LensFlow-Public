package dev.lensflow.app;
oneway interface IAceEvents {
    void phase(String text);
    void choose(in String[] names);
    void ready(String fingerprint);
    void failed(String reason);
}
