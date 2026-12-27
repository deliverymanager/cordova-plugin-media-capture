/*
 *
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 *
*/

var exec = require('cordova/exec');
var helpers = require('./helpers');

/**
 * Round overlay progress bar shown during a timed capture.
 *
 * The overlay is rendered in the Cordova webview as a full-screen, fixed
 * element containing an SVG circle that animates from 0% to 100% over the
 * configured recording duration, with the remaining/elapsed time shown in
 * the centre. It is shown only when a capture is requested with a positive
 * `duration` and is removed automatically when the capture completes,
 * errors, or the timer elapses.
 *
 * @type {Object}
 */
var roundProgressOverlay = (function () {
    var overlay = null;
    var progressCircle = null;
    var timeLabel = null;
    var timer = null;
    var startTime = 0;
    var durationSec = 0;

    var STROKE_WIDTH = 10;
    var RADIUS = 70;
    var DIAMETER = RADIUS * 2;

    var STYLE_ID = 'cordova-media-capture-progress-style';
    var OVERLAY_ID = 'cordova-media-capture-progress-overlay';

    function createOverlay () {
        if (overlay) {
            return;
        }

        var style = document.createElement('style');
        style.id = STYLE_ID;
        style.textContent =
            '#' + OVERLAY_ID + ' {' +
            'position: fixed;' +
            'top: 0; left: 0; width: 100%; height: 100%;' +
            'background: rgba(0, 0, 0, 0.65);' +
            'z-index: 2147483647;' +
            'display: flex;' +
            'flex-direction: column;' +
            'align-items: center;' +
            'justify-content: center;' +
            'font-family: Helvetica, Arial, sans-serif;' +
            '}' +
            '#' + OVERLAY_ID + ' svg {' +
            'width: ' + DIAMETER + 'px;' +
            'height: ' + DIAMETER + 'px;' +
            'transform: rotate(-90deg);' +
            '}' +
            '#' + OVERLAY_ID + ' .track {' +
            'fill: none;' +
            'stroke: #333333;' +
            'stroke-width: ' + STROKE_WIDTH + ';' +
            '}' +
            '#' + OVERLAY_ID + ' .progress {' +
            'fill: none;' +
            'stroke: #00a156;' +
            'stroke-width: ' + STROKE_WIDTH + ';' +
            'stroke-linecap: round;' +
            'transition: stroke-dashoffset 0.2s linear;' +
            '}' +
            '#' + OVERLAY_ID + ' .time {' +
            'margin-top: 16px;' +
            'font-size: 24px;' +
            'font-weight: 600;' +
            'color: #ffffff;' +
            'text-shadow: 0 0 6px rgba(0, 0, 0, 0.6);' +
            '}';

        document.head.appendChild(style);

        var circumference = 2 * Math.PI * RADIUS;

        overlay = document.createElement('div');
        overlay.id = OVERLAY_ID;
        overlay.innerHTML =
            '<svg>' +
            '<circle class="track" cx="' + RADIUS + '" cy="' + RADIUS + '" r="' + RADIUS + '"></circle>' +
            '<circle id="progressCircle" class="progress" cx="' + RADIUS + '" cy="' + RADIUS + '" r="' + RADIUS + '"' +
            ' stroke-dasharray="' + circumference + ',' + circumference + '"' +
            ' stroke-dashoffset="' + circumference + '"></circle>' +
            '</svg>' +
            '<div id="timeLabel" class="time">0:00</div>';

        document.body.appendChild(overlay);
        progressCircle = document.getElementById('progressCircle');
        timeLabel = document.getElementById('timeLabel');
    }

    function formatTime (seconds) {
        var m = Math.floor(seconds / 60);
        var s = Math.floor(seconds % 60);
        return m + ':' + (s < 10 ? '0' : '') + s;
    }

    function update () {
        var elapsed = (Date.now() - startTime) / 1000;
        var remaining = Math.max(0, durationSec - elapsed);
        var pct = durationSec > 0 ? Math.min(1, elapsed / durationSec) : 0;

        var circumference = 2 * Math.PI * RADIUS;
        var offset = circumference * (1 - pct);
        if (progressCircle) {
            progressCircle.style.strokeDashoffset = offset;
        }
        if (timeLabel) {
            timeLabel.textContent = formatTime(remaining);
        }

        if (remaining <= 0) {
            stop();
        }
    }

    function stop () {
        if (timer) {
            clearInterval(timer);
            timer = null;
        }
    }

    function remove () {
        stop();
        if (overlay && overlay.parentNode) {
            overlay.parentNode.removeChild(overlay);
        }
        var style = document.getElementById(STYLE_ID);
        if (style && style.parentNode) {
            style.parentNode.removeChild(style);
        }
        overlay = null;
        progressCircle = null;
        timeLabel = null;
    }

    return {
        /**
         * Show the round progress overlay for a timed capture.
         * @param {number} durationSec Recording duration in seconds.
         */
        show: function (durationSecParam) {
            remove();
            createOverlay();
            durationSec = durationSecParam;
            startTime = Date.now();
            update();
            timer = setInterval(update, 200);
        },

        /**
         * Hide and destroy the overlay.
         */
        hide: remove
    };
})();

/**
 * Launches a capture of different types.
 *
 * @param (DOMString} type
 * @param {Function} successCB
 * @param {Function} errorCB
 * @param {CaptureVideoOptions} options
 */
function _capture (type, successCallback, errorCallback, options) {
    var duration = options && options.duration ? parseInt(options.duration, 10) : 0;

    var win = function (pluginResult) {
        roundProgressOverlay.hide();
        successCallback(helpers.wrapMediaFiles(pluginResult));
    };

    var fail = function (error) {
        roundProgressOverlay.hide();
        if (errorCallback) {
            errorCallback(error);
        }
    };

    // Show the round progress bar overlay for timed video captures.
    if (type === 'captureVideo' && duration > 0) {
        roundProgressOverlay.show(duration);
    }

    exec(win, fail, 'Capture', type, [options]);
}

/**
 * The Capture interface exposes an interface to the camera and microphone of the hosting device.
 */
function Capture () {
    this.supportedAudioModes = [];
    this.supportedImageModes = [];
    this.supportedVideoModes = [];
}

/**
 * Launch audio recorder application for recording audio clip(s).
 *
 * @param {Function} successCB
 * @param {Function} errorCB
 * @param {CaptureAudioOptions} options
 */
Capture.prototype.captureAudio = function (successCallback, errorCallback, options) {
    _capture('captureAudio', successCallback, errorCallback, options);
};

/**
 * Launch camera application for taking image(s).
 *
 * @param {Function} successCB
 * @param {Function} errorCB
 * @param {CaptureImageOptions} options
 */
Capture.prototype.captureImage = function (successCallback, errorCallback, options) {
    _capture('captureImage', successCallback, errorCallback, options);
};

/**
 * Launch device camera application for recording video(s).
 *
 * @param {Function} successCB
 * @param {Function} errorCB
 * @param {CaptureVideoOptions} options
 */
Capture.prototype.captureVideo = function (successCallback, errorCallback, options) {
    _capture('captureVideo', successCallback, errorCallback, options);
};

module.exports = new Capture();
