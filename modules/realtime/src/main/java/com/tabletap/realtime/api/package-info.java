/**
 * Public API of the realtime module: the only types other modules may use (interfaces, DTOs, events it
 * owns). Everything else in {@code com.tabletap.realtime} is private to the module; the architecture tests
 * fail the build if another module reaches past this package.
 */
package com.tabletap.realtime.api;
