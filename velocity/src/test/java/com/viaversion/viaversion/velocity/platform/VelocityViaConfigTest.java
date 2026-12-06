/*
 * This file is part of ViaVersion - https://github.com/ViaVersion/ViaVersion
 * Copyright (C) 2016-2026 ViaVersion and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package com.viaversion.viaversion.velocity.platform;

import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class VelocityViaConfigTest {

    @Test
    void unquotedVersionNamesParseAsNames() {
        // SnakeYAML reads `legacy-fluid-*: 1.8` and `modern-fluid-*: 26.3` as doubles
        Assertions.assertEquals(ProtocolVersion.v1_8, VelocityViaConfig.parseTranslatedVersion(1.8D));
        Assertions.assertEquals(ProtocolVersion.v26_3, VelocityViaConfig.parseTranslatedVersion(26.3D));
    }

    @Test
    void quotedNamesAndProtocolIdsParse() {
        Assertions.assertEquals(ProtocolVersion.v1_8, VelocityViaConfig.parseTranslatedVersion("1.8"));
        Assertions.assertEquals(ProtocolVersion.v1_8, VelocityViaConfig.parseTranslatedVersion(47));
        Assertions.assertEquals(ProtocolVersion.v1_8, VelocityViaConfig.parseTranslatedVersion(47L));
    }

    @Test
    void globMatchesWholeNames() {
        Assertions.assertTrue(VelocityViaConfig.glob("legacy-fluid-*").matcher("legacy-fluid-488zf-gxb7p").matches());
        Assertions.assertFalse(VelocityViaConfig.glob("legacy-fluid-*").matcher("legacy-beta-25bc8-ss626").matches());
        Assertions.assertFalse(VelocityViaConfig.glob("survival").matcher("survival-2").matches());
    }
}
