/*  Copyright (C) 2024 José Rebelo

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.service.devices.cmfwatchpro;

import android.net.Uri;

import org.apache.commons.lang3.ArrayUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder;

public class CmfDataUploader implements CmfCharacteristic.Handler {
    private static final Logger LOG = LoggerFactory.getLogger(CmfDataUploader.class);

    private final CmfWatchProSupport mSupport;

    private CmfFwHelper fwHelper;

    private String faceName;
    private int faceOldId;
    private int faceNewId;

    /** A sound being sent through the watch-face transfer ({@link CmfSounds}); fwHelper stays null then. */
    private volatile byte[] sound;

    public CmfDataUploader(final CmfWatchProSupport support) {
        this.mSupport = support;
    }

    @Override
    public void onCommand(final CmfCommand cmd, final byte[] payload) {
        switch (cmd) {
            case DATA_TRANSFER_WATCHFACE_INIT_1_REPLY: {
                if (payload[0] != 0x01) {
                    LOG.warn("Got unexpected transfer init 1 reply {}", payload[0]);
                    fwHelper = null;
                    soundFinished(payload[0]);
                    return;
                }

                if (fwHelper == null && sound == null) {
                    LOG.warn("Got transfer init 1 reply without a transfer");
                    return;
                }

                if (usesV2Init()) {
                    final ByteBuffer v2 = ByteBuffer.allocate(13).order(ByteOrder.LITTLE_ENDIAN);
                    v2.put((byte) 3);
                    v2.putInt(faceOldId);
                    v2.putInt(faceNewId);
                    v2.putInt(uploadBytes().length);
                    LOG.info("Watchface upload: replacing {} with {} ({})", faceOldId, faceNewId, faceName);
                    mSupport.sendData(
                            "transfer watchface init 2 request",
                            CmfCommand.DATA_TRANSFER_WATCHFACE_INIT_2_V2_REQUEST,
                            v2.array()
                    );
                    return;
                }

                final ByteBuffer buf = ByteBuffer.allocate(9).order(ByteOrder.BIG_ENDIAN);
                buf.put((byte) (0xa5));
                buf.putInt(fwHelper.getBytes().length);
                buf.putInt(new Random().nextInt()); // FIXME watchface ID?

                mSupport.sendData(
                        "transfer watchface init 2 request",
                        CmfCommand.DATA_TRANSFER_WATCHFACE_INIT_2_REQUEST,
                        buf.array()
                );
                return;
            }
            case DATA_TRANSFER_FIRMWARE_INIT_1_REPLY: {
                if (payload[0] != 0x01) {
                    LOG.warn("Got unexpected firmware init 2 reply {}", payload[0]);
                    fwHelper = null;
                    return;
                }

                final ByteBuffer buf = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN);
                // FIXME version a.b.c.d... how to know? this was from 11.0.0.57
                buf.put((byte) (0x0b));
                buf.put((byte) (0x00));
                buf.put((byte) (0x00));
                buf.put((byte) (0x39));

                mSupport.sendFirmware(
                        "transfer firmware init request",
                        CmfCommand.DATA_TRANSFER_FIRMWARE_INIT_2_REQUEST,
                        buf.array()
                );
                return;
            }
            case DATA_TRANSFER_WATCHFACE_INIT_2_V2_REPLY:
                if (payload[0] != 0x01) {
                    LOG.warn("Watch refused watchface upload, code {}", payload[0]);
                    fwHelper = null;
                    if (sound != null) {
                        soundFinished(payload[0]);
                        return;
                    }
                    FaceStudio.onFailed(payload[0] == 0x0a
                            ? "no free slot, or the face to replace is not installed"
                            : "the watch refused it (code " + payload[0] + ")");
                    return;
                }

                setDeviceBusy();
                updateProgress(0, true);

                return;
            case WATCHFACE_LIST:
                FaceStudio.onFaceList(payload);
                return;
            case DATA_TRANSFER_AGPS_INIT_REPLY:
            case DATA_TRANSFER_FIRMWARE_INIT_2_REPLY:
            case DATA_TRANSFER_WATCHFACE_INIT_2_REPLY:
                if (payload[0] != 0x01) {
                    LOG.warn("Got unexpected transfer 2 init reply {}", payload[0]);
                    fwHelper = null;
                    return;
                }

                setDeviceBusy();
                updateProgress(0, true);

                return;
            case DATA_TRANSFER_WATCHFACE_FINISH_ACK_1:
                handleAck1(CmfCommand.DATA_TRANSFER_WATCHFACE_FINISH_ACK_2, payload);
                return;
            case DATA_TRANSFER_FIRMWARE_FINISH_ACK_1:
                // TODO: Confirm if this is being sent in the right characteristic, although it looks
                //  like it does not matter, since it restarts right away
                handleAck1(CmfCommand.DATA_TRANSFER_FIRMWARE_FINISH_ACK_2, payload);
                return;
            case DATA_TRANSFER_AGPS_FINISH_ACK_1:
                handleAck1(CmfCommand.DATA_TRANSFER_AGPS_FINISH_ACK_2, payload);
                return;
            case DATA_CHUNK_REQUEST_AGPS:
                if (fwHelper == null || !fwHelper.isAgps()) {
                    LOG.warn("We are not sending AGPS - refusing request");
                    return;
                }
                handleChunkRequest(CmfCommand.DATA_CHUNK_REQUEST_AGPS, payload);
                return;
            case DATA_CHUNK_REQUEST_WATCHFACE:
                if (sound == null && (fwHelper == null || !fwHelper.isWatchface())) {
                    LOG.warn("We are not sending a watchface - refusing request");
                    return;
                }
                handleChunkRequest(CmfCommand.DATA_CHUNK_WRITE_WATCHFACE, payload);
                return;
            case DATA_CHUNK_REQUEST_FIRMWARE:
                if (fwHelper == null || !fwHelper.isFirmware()) {
                    LOG.warn("We are not sending firmware - refusing request");
                    return;
                }
                handleChunkRequest(CmfCommand.DATA_CHUNK_WRITE_FIRMWARE, payload);
                return;
        }

        LOG.warn("Got unknown data command {}", cmd);
    }

    public void onInstallApp(final Uri uri) {
        if (fwHelper != null || sound != null) {
            LOG.warn("Already installing {}", fwHelper != null ? fwHelper.getUri() : "a sound");
            return;
        }

        fwHelper = new CmfFwHelper(uri, mSupport.getContext());
        if (!fwHelper.isValid()) {
            LOG.warn("Uri {} is not valid", uri);
            fwHelper = null;
            return;
        }

        if (fwHelper.isWatchface()) {
            faceName = FaceStudio.faceName(fwHelper.getBytes());
            faceOldId = FaceStudio.takeOldId();
            // A delete is an upload with new id 0; the file is only filler.
            faceNewId = FaceStudio.takeDelete() ? 0 : FaceStudio.newIdFor(faceName, faceOldId);
            mSupport.sendData(
                    "transfer watchface init request",
                    CmfCommand.DATA_TRANSFER_WATCHFACE_INIT_1_REQUEST,
                    (byte) 0xa5
            );

            return;
        }

        /* FIXME: This is disabled until we figure out how to send the firmware version
        if (fwHelper.isFirmware()) {
            mSupport.sendCommand(
                    "transfer firmware init request",
                    CmfCommand.DATA_TRANSFER_FIRMWARE_INIT_1_REQUEST,
                    (byte) 0xa5
            );

            return;
        }
        */

        LOG.warn("Unsupported fwHelper for {}", fwHelper.getUri());
        fwHelper = null;
    }

    /** Sends a sound file; newId names the sound slot. Returns false when a transfer is already running. */
    public boolean sendSound(final byte[] data, final int newId) {
        if (fwHelper != null || sound != null || !usesV2Init()) {
            return false;
        }
        sound = data;
        faceName = "sound";
        faceOldId = CmfSounds.MAGIC_OLD_ID;
        faceNewId = newId;
        mSupport.sendData(
                "transfer sound init request",
                CmfCommand.DATA_TRANSFER_WATCHFACE_INIT_1_REQUEST,
                (byte) 0xa5
        );
        return true;
    }

    private byte[] uploadBytes() {
        return sound != null ? sound : fwHelper.getBytes();
    }

    /** Ends a sound transfer; code is the watch's answer, 1 meaning accepted. */
    private void soundFinished(final int code) {
        if (sound != null) {
            sound = null;
            CmfSounds.onFinished(code);
        }
    }

    /** Gives up on a sound the watch has stopped asking for. */
    public void cancelSound() {
        if (sound != null) {
            unsetDeviceBusy();
            updateProgress(100, false);
            sound = null;
        }
    }

    private void handleChunkRequest(final CmfCommand commandReply, final byte[] payload) {
        final ByteBuffer buf = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN);
        final int offset = buf.getInt();
        final int length = buf.getInt();
        final int progress = buf.get();

        LOG.debug("Got chunk request: offset={}, length={}, progress={}", offset, length, progress);

        final TransactionBuilder builder = mSupport.createTransactionBuilder("send chunk offset " + offset);
        updateProgress(builder, progress, true);
        if (sound != null) {
            CmfSounds.onProgress(progress);
        }
        if (commandReply == CmfCommand.DATA_CHUNK_WRITE_FIRMWARE) {
            mSupport.sendFirmware(
                    "send firmware chunk",
                    commandReply,
                    ArrayUtils.subarray(uploadBytes(), offset, offset + length)
            );
        } else {
            mSupport.sendData(
                    "send data chunk",
                    commandReply,
                    ArrayUtils.subarray(uploadBytes(), offset, offset + length)
            );
        }
    }

    private void handleAck1(final CmfCommand commandReply, final byte[] payload) {
        final boolean watchface = fwHelper != null && fwHelper.isWatchface();
        final boolean ok = payload[0] == 0x01;
        if (!ok) {
            LOG.warn("Got unexpected transfer finish reply {}", payload[0]);
        }

        LOG.debug("Got transfer finish ack 1");

        unsetDeviceBusy();
        updateProgress(100, false);
        mSupport.sendData("transfer finish", commandReply, (byte) 0xa5);

        if (watchface) {
            if (ok && faceNewId == 0) {
                FaceStudio.onDeleted(faceOldId);
            } else if (ok) {
                FaceStudio.onInstalled(faceNewId, faceName, faceOldId);
            } else if (payload[0] == 0x0a && faceNewId == 0) {
                FaceStudio.onFailed("that face is not installed, or it is the one on the watch's screen");
            } else if (payload[0] == 0x0a) {
                FaceStudio.onFailed("the watch refused to replace that face (same face id, or no free slot)");
            } else {
                FaceStudio.onFailed("the watch rejected the finished upload (code " + payload[0] + ")");
            }
        }
        soundFinished(payload[0]);
        // The transfer is over either way; a later install must be able to start.
        fwHelper = null;
    }

    /** Watch Pro 2 and 3 take the 13-byte init with the id to replace; the first Watch Pro takes the old one. */
    private boolean usesV2Init() {
        final GBDevice device = mSupport.getDevice();
        return device != null && device.getType() != DeviceType.NOTHING_CMF_WATCH_PRO;
    }

    private void updateProgress(final int progressPercent, boolean ongoing) {
        final TransactionBuilder builder = mSupport.createTransactionBuilder("update data upload progress to " + progressPercent);
        updateProgress(builder, progressPercent, ongoing);
        builder.queue();
    }

    private void updateProgress(final TransactionBuilder builder, final int progressPercent, boolean ongoing) {
        final int uploadMessage;
        if (sound != null) {
            uploadMessage = R.string.uploading;
        } else if (fwHelper != null && fwHelper.isWatchface()) {
            uploadMessage = R.string.uploading_watchface;
        } else {
            uploadMessage = R.string.updating_firmware;
        }

        builder.setProgress(
                uploadMessage,
                ongoing,
                progressPercent
        );
    }

    private void setDeviceBusy() {
        final GBDevice device = mSupport.getDevice();
        device.setBusyTask(sound != null ? R.string.uploading : R.string.updating_firmware, mSupport.getContext());
        device.sendDeviceUpdateIntent(mSupport.getContext());
    }

    private void unsetDeviceBusy() {
        final GBDevice device = mSupport.getDevice();
        if (device != null && device.isConnected()) {
            if (device.isBusy()) {
                device.unsetBusyTask();
                device.sendDeviceUpdateIntent(mSupport.getContext());
            }
            device.sendDeviceUpdateIntent(mSupport.getContext());
        }
    }
}
