document.documentElement.classList.add('js');

(() => {
  const number = (value) => Number.parseFloat(value);
  const clamp = (value, minimum, maximum) => Math.min(maximum, Math.max(minimum, value));

  const initialiseCatalogueMedia = () => {
    document.querySelectorAll('.fragment-media__image').forEach(mediaImage => {
      if (mediaImage.dataset.mediaLoadHandlers === 'true') return;
      mediaImage.dataset.mediaLoadHandlers = 'true';

      const figure = mediaImage.closest('[data-fragment-media]');
      if (!figure) return;
      const fallback = figure.querySelector('.fragment-media__fallback');

      const removeFileStatus = () => {
        figure.removeAttribute('data-media-file-state');
        figure.querySelector('[data-media-file-status]')?.remove();
        mediaImage.hidden = false;
      };

      const showFileFailure = () => {
        // The retained Image metadata is still AVAILABLE. This is a browser-only
        // byte/decode failure and must not rewrite the canonical media state or src.
        figure.dataset.mediaFileState = 'FILE_LOAD_FAILED';
        mediaImage.hidden = true;
        let status = figure.querySelector('[data-media-file-status]');
        if (!status) {
          status = document.createElement('p');
          status.className = 'fragment-media__status fragment-media__file-status';
          status.setAttribute('data-media-file-status', 'FILE_LOAD_FAILED');
          status.setAttribute('role', 'status');
          status.setAttribute('aria-live', 'polite');
          if (fallback) figure.insertBefore(status, fallback);
          else figure.append(status);
        }
        status.textContent = 'The image file could not be loaded.';
      };

      mediaImage.addEventListener('load', removeFileStatus);
      mediaImage.addEventListener('error', showFileFailure);

      // Cached images can complete before the deferred script attaches handlers.
      // Do not force a retry or replace the URL: simply reflect the browser result.
      if (mediaImage.complete) {
        if (mediaImage.naturalWidth > 0) removeFileStatus();
        else if (mediaImage.getAttribute('src')) showFileFailure();
      }
    });
  };

  const initialiseMonthReader = () => {
    const reader = document.querySelector('[data-month-reader]');
    if (!reader) return;

    const transcript = reader.querySelector('.month-transcript');
    const isFullMonthView = transcript?.dataset.calendarMonthView === 'true';
    // Page Up/Down should move only the month transcript, never the heading
    // or the source image. Native scrolling remains available inside the list.
    window.addEventListener('keydown', event => {
      if (!transcript || !window.matchMedia('(min-width: 48.001rem)').matches ||
          event.defaultPrevented || event.altKey || event.ctrlKey || event.metaKey ||
          (event.key !== 'PageDown' && event.key !== 'PageUp')) return;
      const active = document.activeElement;
      if (active?.closest('input, textarea, select, [contenteditable="true"], [data-viewer]')) return;
      if (active === transcript || transcript.contains(active)) return; // native transcript scrolling
      event.preventDefault();
      transcript.scrollBy({ top: (event.key === 'PageDown' ? 1 : -1) * transcript.clientHeight * .9,
                            behavior: 'instant' });
    });

    const viewer = reader.querySelector('[data-viewer]');
    const surface = viewer.querySelector('[data-viewer-surface]');
    const svg = viewer.querySelector('[data-viewer-svg]');
    let image = viewer.querySelector('[data-viewer-image]');
    const marquee = viewer.querySelector('[data-viewer-marquee]');
    const maskBase = viewer.querySelector('[data-viewer-mask-base]');
    const maskSelection = viewer.querySelector('[data-viewer-mask-selection]');
    const maskOthers = viewer.querySelector('[data-viewer-mask-others]');
    const dimming = viewer.querySelector('[data-viewer-dimming]');
    const marqueeTargets = viewer.querySelector('[data-viewer-marquee-targets]');
    const pageName = viewer.querySelector('[data-page-name]');
    const diaryName = viewer.querySelector('[data-diary-name]');
    const svgPageName = viewer.querySelector('[data-svg-page-name]');
    const message = viewer.querySelector('[data-viewer-message]');
    const fragments = Array.from(reader.querySelectorAll('[data-reader-fragment]'));
    const pageMarquees = Array.from(reader.querySelectorAll('[data-page-marquee]'));
    const expandButton = viewer.querySelector('[data-viewer-expand]');
    const previousSlot = viewer.querySelector('[data-previous-slot]');
    const nextSlot = viewer.querySelector('[data-next-slot]');
    const fitSelectionButton = viewer.querySelector('[data-viewer-action="fit-selection"]');
    const displayButton = viewer.querySelector('[data-viewer-action="toggle-display"]');
    const pointers = new Map();
    let page = { width: 1, height: 1 };
    let view = { x: 0, y: 0, width: 1, height: 1 };
    let selectedIndex = Math.max(0, fragments.findIndex(item => item.classList.contains('is-selected')));
    let currentPageId = null;
    let previousPointer = null;
    let previousPinch = null;
    // The reader can navigate to a different historical-entry URL when an
    // overlay belongs to a fragment outside the current transcript. Keep the
    // chosen display mode for this browser tab across those page loads.
    const displayModeKey = 'diaries-reader-show-all-marquees';
    const readDisplayMode = () => {
      try { return window.sessionStorage.getItem(displayModeKey) === 'true'; }
      catch (_) { return false; }
    };
    const saveDisplayMode = (value) => {
      try { window.sessionStorage.setItem(displayModeKey, String(value)); }
      catch (_) { /* Reader still works when storage is unavailable. */ }
    };
    let preferredShowAllMarquees = readDisplayMode();
    const effectiveShowAllMarquees = (data) => !data.hasMarquee || preferredShowAllMarquees;
    const renderDisplayMode = (data) => {
      const showAll = effectiveShowAllMarquees(data);
      viewer.classList.toggle('is-show-all', showAll);
      displayButton.textContent = showAll ? 'Show current' : 'Show all';
      displayButton.setAttribute('aria-label', showAll
        ? 'Show only the current source region'
        : 'Show all source regions on this page');
      displayButton.setAttribute('aria-pressed', String(showAll));
      displayButton.disabled = !data.hasMarquee ||
        !pageMarquees.some(region => region.dataset.pageId === data.pageId);
    };
    let sourceImageState = 'idle';
    let selectionViewerMessage = '';
    let sourceRequestId = 0;

    const metadata = (fragment) => ({
      id: fragment.dataset.readerFragment,
      pageId: fragment.dataset.pageId,
      pageName: fragment.dataset.pageName,
      diaryName: fragment.dataset.diaryName,
      imageUrl: fragment.dataset.imageUrl,
      pageWidth: number(fragment.dataset.pageWidth),
      pageHeight: number(fragment.dataset.pageHeight),
      hasMarquee: fragment.dataset.hasMarquee === 'true',
      fragmentType: fragment.dataset.fragmentType || 'MARQUEE',
      mediaState: fragment.dataset.mediaState || 'NOT_APPLICABLE',
      rectangle: {
        x: number(fragment.dataset.marqueeX),
        y: number(fragment.dataset.marqueeY),
        width: number(fragment.dataset.marqueeWidth),
        height: number(fragment.dataset.marqueeHeight)
      },
      url: fragment.dataset.fragmentUrl,
      previousUrl: fragment.dataset.previousUrl,
      nextUrl: fragment.dataset.nextUrl
    });
    currentPageId = metadata(fragments[selectedIndex]).pageId;

    const viewerMessageFor = (data) => {
      if (data.hasMarquee || data.fragmentType === 'IMAGE') return '';
      if (data.fragmentType === 'MARQUEE') {
        return 'The source region is unavailable for this transcription.';
      }
      return 'No source region is available for this fragment type.';
    };

    const renderViewerMessage = () => {
      if (sourceImageState === 'loading') {
        message.textContent = 'Loading source image…';
      } else if (sourceImageState === 'error') {
        message.textContent = 'The source image could not be loaded.';
      } else {
        message.textContent = selectionViewerMessage;
      }
    };

    const bindSourceImageEvents = (node, requestId) => {
      node.addEventListener('load', () => {
        if (requestId !== sourceRequestId || node !== image) return;
        sourceImageState = 'loaded';
        renderViewerMessage();
      });
      node.addEventListener('error', () => {
        if (requestId !== sourceRequestId || node !== image) return;
        sourceImageState = 'error';
        renderViewerMessage();
      });
    };
    bindSourceImageEvents(image, sourceRequestId);

    const replaceSourceImage = (data) => {
      sourceRequestId += 1;
      const requestId = sourceRequestId;
      const replacement = image.cloneNode(false);
      replacement.removeAttribute('href');
      bindSourceImageEvents(replacement, requestId);
      image.replaceWith(replacement);
      image = replacement;
      sourceImageState = 'loading';
      replacement.setAttribute('width', data.pageWidth);
      replacement.setAttribute('height', data.pageHeight);
      replacement.setAttribute('href', data.imageUrl);
      renderViewerMessage();
    };

    const updateViewBox = () => {
      view.width = clamp(view.width, page.width / 12, page.width);
      view.height = clamp(view.height, page.height / 12, page.height);
      svg.setAttribute('viewBox', `${view.x} ${view.y} ${view.width} ${view.height}`);
    };

    const fitPage = () => {
      view = { x: 0, y: 0, width: page.width, height: page.height };
      updateViewBox();
    };

    const fitSelection = (data) => {
      if (!data.hasMarquee) {
        fitPage();
        return;
      }
      const margin = 0.05; // 5% of region dimensions on each side (previously 10%).
      const width = Math.max(data.rectangle.width * (1 + margin * 2), page.width / 12);
      const height = Math.max(data.rectangle.height * (1 + margin * 2), page.height / 12);
      view = {
        x: data.rectangle.x - (width - data.rectangle.width) / 2,
        y: data.rectangle.y - (height - data.rectangle.height) / 2,
        width,
        height
      };
      updateViewBox();
    };

    const sourcePoint = (clientX, clientY) => {
      const point = svg.createSVGPoint();
      point.x = clientX;
      point.y = clientY;
      const matrix = svg.getScreenCTM();
      return matrix ? point.matrixTransform(matrix.inverse()) : { x: view.x + view.width / 2, y: view.y + view.height / 2 };
    };

    const zoomAt = (clientX, clientY, factor) => {
      const anchor = sourcePoint(clientX, clientY);
      const width = clamp(view.width * factor, page.width / 12, page.width);
      const height = clamp(view.height * factor, page.height / 12, page.height);
      const xRatio = view.width === 0 ? 0.5 : (anchor.x - view.x) / view.width;
      const yRatio = view.height === 0 ? 0.5 : (anchor.y - view.y) / view.height;
      view = { x: anchor.x - width * xRatio, y: anchor.y - height * yRatio, width, height };
      updateViewBox();
    };

    const keepMarqueeVisible = (data) => {
      if (!data.hasMarquee) return;
      const rectangle = data.rectangle;
      if (rectangle.x < view.x) view.x = rectangle.x;
      if (rectangle.y < view.y) view.y = rectangle.y;
      if (rectangle.x + rectangle.width > view.x + view.width) {
        view.x = rectangle.x + rectangle.width - view.width;
      }
      if (rectangle.y + rectangle.height > view.y + view.height) {
        view.y = rectangle.y + rectangle.height - view.height;
      }
      updateViewBox();
    };

    const setNavigationLink = (slot, index, label, attribute) => {
      slot.replaceChildren();
      const local = index >= 0 && index < fragments.length;
      const current = metadata(fragments[selectedIndex]);
      const externalUrl = attribute === 'data-previous-fragment' ? current.previousUrl : current.nextUrl;
      if (!local && !externalUrl) return;
      const link = document.createElement('a');
      link.href = local ? metadata(fragments[index]).url : externalUrl;
      link.textContent = label;
      link.setAttribute(attribute, '');
      if (local) link.addEventListener('click', event => {
        event.preventDefault();
        selectFragment(index, true);
        fragments[index].scrollIntoView({ block: 'center' });
        fragments[index].querySelector('[data-fragment-selector]')?.focus({ preventScroll: true });
      });
      slot.append(link);
    };

    const selectFromMarquee = (index) => {
      selectFragment(index, true);
      fragments[index].scrollIntoView({ block: 'center' });
      surface.focus({ preventScroll: true });
    };

    const renderMarqueeTargets = (selectedData) => {
      marqueeTargets.replaceChildren();
      maskOthers.replaceChildren();
      if (!effectiveShowAllMarquees(selectedData)) return;
      pageMarquees.forEach(region => {
        if (region.dataset.pageId !== selectedData.pageId ||
            (selectedData.hasMarquee && region.dataset.pageMarquee === selectedData.id)) return;
        const x = region.dataset.marqueeX;
        const y = region.dataset.marqueeY;
        const width = region.dataset.marqueeWidth;
        const height = region.dataset.marqueeHeight;

        const maskHole = document.createElementNS('http://www.w3.org/2000/svg', 'rect');
        maskHole.setAttribute('x', x);
        maskHole.setAttribute('y', y);
        maskHole.setAttribute('width', width);
        maskHole.setAttribute('height', height);
        maskHole.setAttribute('fill', 'black');
        maskOthers.append(maskHole);

        const target = document.createElementNS('http://www.w3.org/2000/svg', 'rect');
        target.classList.add('marquee-target');
        target.setAttribute('x', x);
        target.setAttribute('y', y);
        target.setAttribute('width', width);
        target.setAttribute('height', height);
        target.setAttribute('role', 'link');
        target.setAttribute('tabindex', '0');
        target.setAttribute('aria-label', 'Open another transcribed passage');
        const selectTarget = () => {
          const localIndex = fragments.findIndex(fragment =>
            fragment.dataset.readerFragment === region.dataset.pageMarquee);
          if (localIndex >= 0) selectFromMarquee(localIndex);
          else window.location.assign(region.dataset.fragmentUrl);
        };
        target.addEventListener('pointerdown', event => event.stopPropagation());
        target.addEventListener('click', event => {
          event.stopPropagation();
          selectTarget();
        });
        target.addEventListener('keydown', event => {
          if (event.key !== 'Enter' && event.key !== ' ') return;
          event.preventDefault();
          selectTarget();
        });
        marqueeTargets.append(target);
      });
    };

    const renderSelectedRegion = (data) => {
      if (data.hasMarquee) {
        marquee.setAttribute('x', data.rectangle.x);
        marquee.setAttribute('y', data.rectangle.y);
        marquee.setAttribute('width', data.rectangle.width);
        marquee.setAttribute('height', data.rectangle.height);
        maskSelection.setAttribute('x', data.rectangle.x);
        maskSelection.setAttribute('y', data.rectangle.y);
        maskSelection.setAttribute('width', data.rectangle.width);
        maskSelection.setAttribute('height', data.rectangle.height);
      } else {
        // Explicitly clear the old geometry rather than merely hiding it. This
        // prevents an IMAGE selection inheriting a previous MARQUEE cut-out.
        for (const element of [marquee, maskSelection]) {
          element.setAttribute('x', '0');
          element.setAttribute('y', '0');
          element.setAttribute('width', '0');
          element.setAttribute('height', '0');
        }
      }
      marquee.classList.toggle('is-unavailable', !data.hasMarquee);
      viewer.classList.toggle('has-selection', data.hasMarquee);
      fitSelectionButton.disabled = !data.hasMarquee;
      renderDisplayMode(data);
    };

    const selectFragment = (index, addHistory) => {
      if (index < 0 || index >= fragments.length) return;
      // A month or different historical day must become a normal canonical
      // navigation; history must never point to entries absent from this DOM.
      const target = metadata(fragments[index]);
      const currentDay = window.location.pathname.match(/\/\d{4}\/\d{2}\/\d{2}(?:\/\d+)?$/)?.[0];
      const targetDay = new URL(target.url, window.location.origin).pathname.match(/\/\d{4}\/\d{2}\/\d{2}/)?.[0];
      // In the full-month view selecting a transcription only changes the
      // source scan and selected marquee. The explicit Open entry link is the
      // sole action that switches to a dated/individual-entry URL.
      if (addHistory && !isFullMonthView && (!currentDay || !currentDay.startsWith(targetDay))) {
        window.location.assign(target.url);
        return;
      }
      const previousData = selectedIndex >= 0 && selectedIndex < fragments.length
        ? metadata(fragments[selectedIndex])
        : null;
      const fragment = fragments[index];
      const data = metadata(fragment);
      const pageChanged = currentPageId !== null && currentPageId !== data.pageId;
      const leavingSelectedRegion = Boolean(previousData?.hasMarquee && !data.hasMarquee);
      selectedIndex = index;
      fragments.forEach((item, itemIndex) => {
        const selected = itemIndex === index;
        item.classList.toggle('is-selected', selected);
        if (selected) item.setAttribute('aria-current', 'true');
        else item.removeAttribute('aria-current');
        const selector = item.querySelector('[data-fragment-selector]');
        if (selector) selector.setAttribute('aria-pressed', String(selected));
      });

      page = { width: data.pageWidth, height: data.pageHeight };
      image.setAttribute('width', data.pageWidth);
      image.setAttribute('height', data.pageHeight);
      maskBase.setAttribute('width', data.pageWidth);
      maskBase.setAttribute('height', data.pageHeight);
      dimming.setAttribute('width', data.pageWidth);
      dimming.setAttribute('height', data.pageHeight);
      renderSelectedRegion(data);
      renderMarqueeTargets(data);
      pageName.textContent = data.pageName;
      diaryName.textContent = data.diaryName || '';
      svgPageName.textContent = data.pageName;
      selectionViewerMessage = viewerMessageFor(data);
      renderViewerMessage();

      if (currentPageId !== data.pageId) replaceSourceImage(data);
      currentPageId = data.pageId;

      // IMAGE/unknown selection must not retain a zoomed "fit selection" view
      // from the previous MARQUEE, even when both fragments share the same Page.
      if (!data.hasMarquee || pageChanged || leavingSelectedRegion || view.width === 1) fitPage();
      else keepMarqueeVisible(data);

      setNavigationLink(previousSlot, index - 1, '← Previous fragment', 'data-previous-fragment');
      setNavigationLink(nextSlot, index + 1, 'Next fragment →', 'data-next-fragment');
      if (addHistory && !isFullMonthView) window.history.pushState({ fragmentId: data.id }, '', data.url);
    };

    fragments.forEach((fragment, index) => {
      const selector = fragment.querySelector('[data-fragment-selector]');
      selector.addEventListener('click', event => {
        if (event.target.closest('a')) return;
        selectFragment(index, true);
      });
      selector.addEventListener('keydown', event => {
        if (event.target !== selector || (event.key !== 'Enter' && event.key !== ' ')) return;
        event.preventDefault();
        selectFragment(index, true);
      });
    });

    viewer.querySelectorAll('[data-viewer-action]').forEach(button => {
      button.addEventListener('click', () => {
        const bounds = surface.getBoundingClientRect();
        const centreX = bounds.left + bounds.width / 2;
        const centreY = bounds.top + bounds.height / 2;
        const action = button.dataset.viewerAction;
        if (action === 'zoom-in') zoomAt(centreX, centreY, 0.8);
        if (action === 'zoom-out') zoomAt(centreX, centreY, 1.25);
        if (action === 'fit-page') fitPage();
        if (action === 'fit-selection') fitSelection(metadata(fragments[selectedIndex]));
        if (action === 'toggle-display') {
          const data = metadata(fragments[selectedIndex]);
          if (button.disabled || !data.hasMarquee) return;
          preferredShowAllMarquees = !preferredShowAllMarquees;
          saveDisplayMode(preferredShowAllMarquees);
          renderDisplayMode(data);
          renderMarqueeTargets(data);
          // Every region on the physical page must be inside the viewport in
          // Show all mode; retain the selected focus outline in both modes.
          if (effectiveShowAllMarquees(data)) fitPage();
        }
        surface.focus();
      });
    });

    surface.addEventListener('wheel', event => {
      if (document.activeElement !== surface) return;
      event.preventDefault();
      zoomAt(event.clientX, event.clientY, Math.exp(event.deltaY * 0.0015));
    }, { passive: false });

    surface.addEventListener('pointerdown', event => {
      surface.focus();
      surface.setPointerCapture(event.pointerId);
      pointers.set(event.pointerId, { x: event.clientX, y: event.clientY });
      previousPointer = { x: event.clientX, y: event.clientY };
      previousPinch = null;
    });
    surface.addEventListener('pointermove', event => {
      if (!pointers.has(event.pointerId)) return;
      pointers.set(event.pointerId, { x: event.clientX, y: event.clientY });
      const values = Array.from(pointers.values());
      if (values.length === 1 && previousPointer) {
        const previousSourcePoint = sourcePoint(previousPointer.x, previousPointer.y);
        const currentSourcePoint = sourcePoint(event.clientX, event.clientY);
        view.x -= currentSourcePoint.x - previousSourcePoint.x;
        view.y -= currentSourcePoint.y - previousSourcePoint.y;
        previousPointer = { x: event.clientX, y: event.clientY };
        updateViewBox();
      } else if (values.length === 2) {
        const distance = Math.hypot(values[1].x - values[0].x, values[1].y - values[0].y);
        const centre = { x: (values[0].x + values[1].x) / 2, y: (values[0].y + values[1].y) / 2 };
        if (previousPinch && distance > 0) zoomAt(centre.x, centre.y, previousPinch.distance / distance);
        previousPinch = { distance, centre };
        previousPointer = null;
      }
    });
    const finishPointer = event => {
      pointers.delete(event.pointerId);
      previousPinch = null;
      const remaining = Array.from(pointers.values())[0];
      previousPointer = remaining || null;
    };
    surface.addEventListener('pointerup', finishPointer);
    surface.addEventListener('pointercancel', finishPointer);

    expandButton.addEventListener('click', () => {
      const expanded = !viewer.classList.contains('is-expanded');
      viewer.classList.toggle('is-expanded', expanded);
      expandButton.setAttribute('aria-expanded', String(expanded));
      expandButton.textContent = expanded ? 'Close expanded image' : 'Expand image';
      document.body.classList.toggle('viewer-is-expanded', expanded);
      window.requestAnimationFrame(fitPage);
    });

    window.addEventListener('keydown', event => {
      if (event.key === 'Escape' && viewer.classList.contains('is-expanded')) expandButton.click();
    });
    window.addEventListener('popstate', () => {
      const fragmentId = window.location.pathname.match(/\/(\d+)\/(\d{2})\/(\d{2})\/(\d+)$/)?.[4]
        || new URL(window.location.href).searchParams.get('fragment');
      const index = fragments.findIndex(item => item.dataset.readerFragment === fragmentId);
      if (index >= 0) selectFragment(index, false);
      else if (fragments.length) selectFragment(0, false);
    });
    if ('ResizeObserver' in window) new ResizeObserver(() => updateViewBox()).observe(surface);
    selectFragment(selectedIndex, false);
    fitPage();

  };

  const initialiseLegacySourcePage = () => {
    const sourcePage = document.querySelector('[data-source-page]');
    if (!sourcePage) return;
    const marquees = Array.from(sourcePage.querySelectorAll('[data-marquee-fragment]'));
    const transcripts = Array.from(sourcePage.querySelectorAll('[data-transcript-fragment]'));
    const ids = new Set(transcripts.map(item => item.dataset.transcriptFragment));
    if (ids.size === 0) return;

    const select = (id, addHistory = false) => {
      if (!ids.has(id)) return;
      marquees.forEach(item => item.classList.toggle('is-selected', item.dataset.marqueeFragment === id));
      transcripts.forEach(item => {
        const selected = item.dataset.transcriptFragment === id;
        item.classList.toggle('is-selected', selected);
        if (selected) item.setAttribute('aria-current', 'true');
        else item.removeAttribute('aria-current');
      });
      sourcePage.querySelectorAll('[data-fragment-selector]').forEach(button =>
        button.setAttribute('aria-pressed', String(button.dataset.fragmentSelector === id)));
      if (addHistory) window.history.pushState({ fragmentId: id }, '', `#fragment-${id}`);
    };

    const restoreFromLocation = () => {
      const hashId = window.location.hash.match(/^#fragment-(\d+)$/)?.[1];
      select(ids.has(hashId) ? hashId : transcripts[0].dataset.transcriptFragment, false);
    };

    sourcePage.querySelectorAll('[data-fragment-selector]').forEach(button =>
      button.addEventListener('click', () => select(button.dataset.fragmentSelector, true)));
    window.addEventListener('popstate', restoreFromLocation);
    window.addEventListener('hashchange', restoreFromLocation);
    restoreFromLocation();
  };

  initialiseCatalogueMedia();
  initialiseMonthReader();
  initialiseLegacySourcePage();
})();
