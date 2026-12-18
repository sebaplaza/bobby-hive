package io.github.sebaplaza.bobbyhive;

import java.nio.file.Path;

/** Added to Bobby's FakeChunkStorage by a mixin. */
public interface HiveStorage {
    Path bobbyhive$directory();
}
