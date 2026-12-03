// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

#include <munit.h>

#include <chiaki/streamconnection.h>
#include <chiaki/session.h>

static MunitResult test_recv_timeout_disabled(const MunitParameter params[], void *user)
{
	// 0 keeps the legacy behavior: never time out
	munit_assert(!chiaki_stream_connection_recv_timed_out(1000000, 0, 0));
	munit_assert(!chiaki_stream_connection_recv_timed_out(0, 0, 0));
	return MUNIT_OK;
}

static MunitResult test_recv_timeout_basic(const MunitParameter params[], void *user)
{
	munit_assert(!chiaki_stream_connection_recv_timed_out(1000, 1000, 5000));
	munit_assert(!chiaki_stream_connection_recv_timed_out(5999, 1000, 5000));
	munit_assert(chiaki_stream_connection_recv_timed_out(6000, 1000, 5000));
	munit_assert(chiaki_stream_connection_recv_timed_out(60000, 1000, 5000));
	return MUNIT_OK;
}

static MunitResult test_recv_timeout_wraparound(const MunitParameter params[], void *user)
{
	// the timestamps are truncated to 32 bits, so they wrap around after ~49 days of uptime
	uint32_t last = UINT32_MAX - 1000;
	munit_assert(!chiaki_stream_connection_recv_timed_out(UINT32_MAX, last, 5000));
	munit_assert(!chiaki_stream_connection_recv_timed_out(3000, last, 5000)); // 4002 ms later, wrapped
	munit_assert(chiaki_stream_connection_recv_timed_out(4000, last, 5000)); // 5002 ms later
	return MUNIT_OK;
}

static MunitResult test_recv_timeout_receive_newer_than_now(const MunitParameter params[], void *user)
{
	// The takion thread may update last_recv right after the heartbeat loop sampled "now".
	// That is a packet that was just received, never a ~49 day gap.
	munit_assert(!chiaki_stream_connection_recv_timed_out(1000, 1001, 5000));
	munit_assert(!chiaki_stream_connection_recv_timed_out(1000, 1050, 5000));
	munit_assert(!chiaki_stream_connection_recv_timed_out(UINT32_MAX, 5, 5000)); // newer across the wrap
	return MUNIT_OK;
}

static MunitResult test_quit_reason_timeout(const MunitParameter params[], void *user)
{
	munit_assert(chiaki_quit_reason_is_error(CHIAKI_QUIT_REASON_STREAM_CONNECTION_TIMEOUT));
	const char *s = chiaki_quit_reason_string(CHIAKI_QUIT_REASON_STREAM_CONNECTION_TIMEOUT);
	munit_assert_not_null(s);
	munit_assert_string_not_equal(s, chiaki_quit_reason_string(CHIAKI_QUIT_REASON_NONE)); // not the "Unknown" fallback
	return MUNIT_OK;
}

MunitTest tests_stream_connection[] = {
	{ "/recv_timeout_disabled", test_recv_timeout_disabled, NULL, NULL, MUNIT_TEST_OPTION_NONE, NULL },
	{ "/recv_timeout_basic", test_recv_timeout_basic, NULL, NULL, MUNIT_TEST_OPTION_NONE, NULL },
	{ "/recv_timeout_wraparound", test_recv_timeout_wraparound, NULL, NULL, MUNIT_TEST_OPTION_NONE, NULL },
	{ "/recv_timeout_receive_newer_than_now", test_recv_timeout_receive_newer_than_now, NULL, NULL, MUNIT_TEST_OPTION_NONE, NULL },
	{ "/quit_reason_timeout", test_quit_reason_timeout, NULL, NULL, MUNIT_TEST_OPTION_NONE, NULL },
	{ NULL, NULL, NULL, NULL, MUNIT_TEST_OPTION_NONE, NULL }
};
