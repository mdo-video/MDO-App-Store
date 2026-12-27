package it.mdovideo.store;

// Only one fixed settings screen; no generic shell or configuration API.
interface IXiaomiSetup {
    String openPermissions() = 0;
    void destroy() = 16777114;
}
