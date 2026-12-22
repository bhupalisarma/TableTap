package com.tabletap.archfixture.bad.catalog.internal;

import com.tabletap.archfixture.bad.platform.inmemory.InMemoryThing;

/** Violation: business code depending on a run-mode implementation. */
public class UsesPlatform {
    InMemoryThing thing;
}
