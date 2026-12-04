// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.metallic.chiaki.common

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.view.Display

object HdrSupport
{
	/** The display can show HDR10 content. */
	fun isDisplayHdrCapable(context: Context): Boolean
	{
		val display = (context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.getDisplay(Display.DEFAULT_DISPLAY) ?: return false
		// Display.Mode.getSupportedHdrTypes() only exists from API 34; older releases use Display.getHdrCapabilities()
		return if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
			display.isHdr && display.mode.supportedHdrTypes.contains(Display.HdrCapabilities.HDR_TYPE_HDR10)
		else
			@Suppress("DEPRECATION") display.hdrCapabilities?.supportedHdrTypes?.contains(Display.HdrCapabilities.HDR_TYPE_HDR10) == true
	}

	/** A hardware decoder for 10 bit HEVC exists. */
	fun isHevcMain10DecoderAvailable(): Boolean =
		MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
			!info.isEncoder && info.supportedTypes.contains(MediaFormat.MIMETYPE_VIDEO_HEVC) &&
				info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_HEVC).profileLevels.any {
					it.profile == android.media.MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
				}
		}
}
