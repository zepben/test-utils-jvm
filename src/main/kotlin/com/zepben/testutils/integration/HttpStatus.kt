/*
 * Copyright 2026 Zeppelin Bend Pty Ltd
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.zepben.testutils.integration

/** 5xx, 408 Request Timeout and 429 Too Many Requests. */
internal fun Int.isRetryableHttpStatus(): Boolean = this in 500..599 || this == 408 || this == 429
