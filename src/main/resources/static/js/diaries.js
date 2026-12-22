document.documentElement.classList.add('js');

(() => {
  const number = (value) => Number.parseFloat(value);
  const clamp = (value, minimum, maximum) => Math.min(maximum, Math.max(minimum, value));

  // 0085-FEAT: one rule and one behaviour for every page's top bar. Below the wide
  // limit on a touch screen, or on a short screen, the bar is hidden; a tap shows it
  // for about 4 s, it stays while its menu is open or it has keyboard focus, and it is
  // shown briefly when a page opens. Keep in step with the @media rules in diaries.css.
  const overlayQuery = window.matchMedia('(max-width: 68.6875rem) and (pointer: coarse), '
      + '(max-width: 68.6875rem) and (max-height: 30rem)');
  const createAutoHideBar = ({ root, bar, menu, active = () => overlayQuery.matches }) => {
    let timer = null;
    const show = () => {
      root.classList.add('is-chrome-visible');
      window.clearTimeout(timer);
      timer = window.setTimeout(() => {
        if (!menu?.open) root.classList.remove('is-chrome-visible');
      }, 4000);
    };
    const toggle = () => {
      if (!active()) return;
      if (root.classList.contains('is-chrome-visible') && !menu?.open) {
        window.clearTimeout(timer);
        root.classList.remove('is-chrome-visible');
      } else {
        show();
      }
    };
    bar.addEventListener('focusin', () => { if (active()) show(); });
    if (menu) menu.addEventListener('toggle', () => {
      if (menu.open) { root.classList.add('is-chrome-visible'); window.clearTimeout(timer); }
      else if (active()) show();
    });
    return { show, toggle, showBriefly: () => { if (active()) show(); } };
  };
  // A tap (not a drag or scroll) outside the bar and away from links and buttons.
  const onPlainTap = (area, ignore, handler) => {
    let start = null;
    area.addEventListener('pointerdown', event => {
      start = ignore(event.target) ? null : { x: event.clientX, y: event.clientY, time: event.timeStamp };
    });
    area.addEventListener('pointerup', event => {
      const begun = start;
      start = null;
      if (!begun || event.target.closest('a, button, summary, input, select, label, details[open]')) return;
      if (Math.hypot(event.clientX - begun.x, event.clientY - begun.y) < 10
          && event.timeStamp - begun.time < 300) handler(event);
    });
  };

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
    const pageName = reader.querySelector('[data-page-name]');
    const diaryName = reader.querySelector('[data-diary-name]');
    const svgPageName = viewer.querySelector('[data-svg-page-name]');
    const message = viewer.querySelector('[data-viewer-message]');
    const fragments = Array.from(reader.querySelectorAll('[data-reader-fragment]'));
    const pageMarquees = Array.from(reader.querySelectorAll('[data-page-marquee]'));
    const expandButton = viewer.querySelector('[data-viewer-expand]');
    const previousSlot = viewer.querySelector('[data-previous-slot]');
    const nextSlot = viewer.querySelector('[data-next-slot]');
    const fitSelectionButton = reader.querySelector('[data-viewer-action="fit-selection"]');
    const displayButton = reader.querySelector('[data-viewer-action="toggle-display"]');
    const pointers = new Map();
    // 0085-FEAT: panels (pager below the wide limit, columns above).
    const panelsBox = reader.querySelector('[data-reader-panels]');
    const panels = Array.from(reader.querySelectorAll('[data-panel]'));
    const tabs = Array.from(reader.querySelectorAll('[data-panel-tab]'));
    const dots = Array.from(reader.querySelectorAll('[data-dot]'));
    const menu = reader.querySelector('[data-reader-menu]');
    const wideQuery = window.matchMedia('(min-width: 68.75rem)');
    // 0085-FEAT: one panel at a time on a touch screen (or a short screen): the bar
    // hides (shared createAutoHideBar) and dots show the panel.
    const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
    const isPager = () => !wideQuery.matches;
    const panelIndex = (name) => panels.findIndex(item => item.dataset.panel === name);
    let currentPanel = Math.max(0, panelIndex('entry'));
    let gesture = null;
    let pendingTap = null;
    let lastTap = null;
    const markPanel = (index) => {
      currentPanel = index;
      const name = panels[index]?.dataset.panel;
      tabs.forEach(tab => {
        if (tab.dataset.panelTab === name) tab.setAttribute('aria-current', 'true');
        else tab.removeAttribute('aria-current');
      });
      dots.forEach(dot => dot.classList.toggle('is-current', dot.dataset.dot === name));
    };
    // 0085-FEAT: Safari can move a scroll-snap pager by itself (it re-snaps after
    // changes inside a panel). The pager only changes panel on the user's own
    // scrolling (touch, wheel, keys) or through showPanel; anything else is undone.
    let userScrollUntil = 0;
    let programmaticUntil = 0;
    let userTouching = false;
    const showPanel = (index, smooth) => {
      const target = clamp(index, 0, panels.length - 1);
      programmaticUntil = performance.now() + 1000;
      markPanel(target);
      if (!isPager() || !panelsBox) return;
      panelsBox.scrollTo({ left: target * panelsBox.clientWidth,
                           behavior: smooth && !reducedMotion.matches ? 'smooth' : 'instant' });
    };
    // 0085-FEAT: keep the current panel when the bar's buttons or a region on the image
    // open another day (a full page load). A day chosen in the Month list opens on Entry.
    const carryKey = 'diaries-reader-carry';
    const carryPanel = () => {
      try {
        window.sessionStorage.setItem(carryKey,
          JSON.stringify({ panel: panels[currentPanel]?.dataset.panel, at: Date.now() }));
      } catch (_) { /* opens on Entry */ }
    };
    try {
      const carried = JSON.parse(window.sessionStorage.getItem(carryKey) || 'null');
      window.sessionStorage.removeItem(carryKey);
      if (carried && Date.now() - carried.at < 15000 && panelIndex(carried.panel) >= 0) {
        currentPanel = panelIndex(carried.panel);
      }
    } catch (_) { /* opens on Entry */ }
    reader.querySelectorAll('.reader-nav a').forEach(link => link.addEventListener('click', carryPanel));
    const cancelSwipe = () => {
      if (gesture?.mode === 'swipe') {
        panelsBox.style.scrollSnapType = '';
        showPanel(currentPanel, true);
      }
      gesture = null;
    };
    const chrome = createAutoHideBar({ root: reader, bar: reader.querySelector('[data-reader-bar]'), menu });
    const toggleChrome = chrome.toggle;
    // A single tap on the image shows or hides the bar (short screens); a
    // double tap switches between the whole page and a closer view.
    const handleSourceTap = (x, y, time) => {
      if (lastTap && time - lastTap.time < 300 && Math.hypot(x - lastTap.x, y - lastTap.y) < 30) {
        window.clearTimeout(pendingTap);
        lastTap = null;
        const fitted = view.width >= page.width * 0.998 && view.height >= page.height * 0.998;
        if (fitted) zoomAt(x, y, 0.4); else fitPage();
        return;
      }
      lastTap = { x, y, time };
      window.clearTimeout(pendingTap);
      pendingTap = window.setTimeout(() => { lastTap = null; toggleChrome(); }, 300);
    };
    const keepViewOnPage = () => {
      if (view.width < page.width) view.x = clamp(view.x, 0, page.width - view.width);
      if (view.height < page.height) view.y = clamp(view.y, 0, page.height - view.height);
    };
    if (panelsBox) {
      tabs.forEach(tab => tab.addEventListener('click', event => {
        event.preventDefault();
        showPanel(panelIndex(tab.dataset.panelTab), true);
      }));
      panelsBox.addEventListener('touchstart', event => {
        if (!surface.contains(event.target)) userTouching = true;
      }, { passive: true });
      const touchFinished = () => {
        if (userTouching) userScrollUntil = performance.now() + 1000; // momentum and snap
        userTouching = false;
      };
      panelsBox.addEventListener('touchend', touchFinished, { passive: true });
      panelsBox.addEventListener('touchcancel', touchFinished, { passive: true });
      panelsBox.addEventListener('wheel', () => { userScrollUntil = performance.now() + 800; }, { passive: true });
      panelsBox.addEventListener('keydown', () => { userScrollUntil = performance.now() + 800; });
      panelsBox.addEventListener('scroll', () => {
        if (!isPager() || gesture?.mode === 'swipe' || panelsBox.clientWidth === 0) return;
        const now = performance.now();
        if (!userTouching && now > userScrollUntil && now > programmaticUntil) {
          const expected = currentPanel * panelsBox.clientWidth;
          if (Math.abs(panelsBox.scrollLeft - expected) > 1) panelsBox.scrollLeft = expected;
          return;
        }
        const index = Math.round(panelsBox.scrollLeft / panelsBox.clientWidth);
        if (index !== currentPanel) markPanel(clamp(index, 0, panels.length - 1));
      }, { passive: true });
      // Keep the same panel in view when the screen rotates or the window is resized.
      if ('ResizeObserver' in window) new ResizeObserver(() => {
        programmaticUntil = performance.now() + 300;
        if (isPager()) panelsBox.scrollLeft = currentPanel * panelsBox.clientWidth;
      }).observe(panelsBox);
      // Taps outside the image (Entry, Month) also show or hide the bar on short screens.
      let tapStart = null;
      panelsBox.addEventListener('pointerdown', event => {
        tapStart = surface.contains(event.target) ? null : { x: event.clientX, y: event.clientY, time: event.timeStamp };
      });
      panelsBox.addEventListener('pointerup', event => {
        if (!tapStart || event.target.closest('a, button, summary, input, select')) return;
        // A tap on another entry selects it (the click handler); a tap on the current
        // entry or on empty space shows the bar.
        const entry = event.target.closest('.reader-fragment');
        if (entry && !entry.classList.contains('is-selected')) { tapStart = null; return; }
        if (Math.hypot(event.clientX - tapStart.x, event.clientY - tapStart.y) < 10
            && event.timeStamp - tapStart.time < 300) toggleChrome();
        tapStart = null;
      });
    }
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
      if (!displayButton) return;
      if (displayButton.type === 'checkbox') {
        // 0085-FEAT: an on/off switch labelled "Show all".
        displayButton.checked = showAll;
      } else {
        displayButton.textContent = showAll ? 'Show current' : 'Show all';
        displayButton.setAttribute('aria-label', showAll
          ? 'Show only the current source region'
          : 'Show all source regions on this page');
        displayButton.setAttribute('aria-pressed', String(showAll));
      }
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

    // 0085-FEAT: "Fit page" / "Fit selection" is a setting, kept for this browser tab:
    // it is applied when the page opens and whenever another entry is selected.
    const fitButtons = Array.from(reader.querySelectorAll('[data-viewer-action="fit-page"], [data-viewer-action="fit-selection"]'));
    const fitKey = 'diaries-reader-fit';
    let preferredFit = 'page';
    try { if (window.sessionStorage.getItem(fitKey) === 'selection') preferredFit = 'selection'; } catch (_) { /* default */ }
    const renderFitButtons = () => fitButtons.forEach(button => button.setAttribute('aria-pressed',
      String(button.dataset.viewerAction === (preferredFit === 'selection' ? 'fit-selection' : 'fit-page'))));
    const setPreferredFit = (fit) => {
      preferredFit = fit;
      try { window.sessionStorage.setItem(fitKey, fit); } catch (_) { /* still works for this page */ }
      renderFitButtons();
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

    const applyFit = (data) => {
      if (preferredFit === 'selection' && data.hasMarquee) fitSelection(data);
      else fitPage();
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
      if (!slot) return;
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
        scrollEntryTo(fragments[index]);
        fragments[index].querySelector('[data-fragment-selector]')?.focus({ preventScroll: true });
      });
      slot.append(link);
    };

    // 0085-FEAT: scroll only the Entry panel; scrollIntoView would also move the pager.
    const scrollEntryTo = (element) => {
      const entryPanel = element.closest('[data-panel]');
      if (!entryPanel) return;
      const offset = element.getBoundingClientRect().top - entryPanel.getBoundingClientRect().top;
      entryPanel.scrollTop += offset - entryPanel.clientHeight / 3;
    };

    const selectFromMarquee = (index) => {
      selectFragment(index, true);
      scrollEntryTo(fragments[index]);
      surface.focus({ preventScroll: true });
    };

    // 0085-FEAT: the region of another entry on the current page under a point,
    // whether or not "Show all" is on. The smallest region wins where they overlap.
    const regionAt = (clientX, clientY) => {
      const selectedData = metadata(fragments[selectedIndex]);
      const point = sourcePoint(clientX, clientY);
      let best = null;
      pageMarquees.forEach(region => {
        if (region.dataset.pageId !== selectedData.pageId ||
            (selectedData.hasMarquee && region.dataset.pageMarquee === selectedData.id)) return;
        const x = Number(region.dataset.marqueeX);
        const y = Number(region.dataset.marqueeY);
        const width = Number(region.dataset.marqueeWidth);
        const height = Number(region.dataset.marqueeHeight);
        if (!(width > 0 && height > 0)) return;
        if (point.x < x || point.x > x + width || point.y < y || point.y > y + height) return;
        if (!best || width * height < best.area) best = { region, area: width * height };
      });
      return best ? best.region : null;
    };
    const selectRegion = (region) => {
      const localIndex = fragments.findIndex(fragment =>
        fragment.dataset.readerFragment === region.dataset.pageMarquee);
      if (localIndex >= 0) selectFromMarquee(localIndex);
      else { carryPanel(); window.location.assign(region.dataset.fragmentUrl); }
    };

    const renderMarqueeTargets = (selectedData) => {
      marqueeTargets.replaceChildren();
      maskOthers.replaceChildren();
      // 0085-FEAT: other entries' regions are drawn only with "Show all" on; they can
      // be tapped either way (regionAt).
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
        // Pointer taps are handled by the surface (regionAt), so a pan or swipe
        // may start on a region; the keyboard still activates it here.
        const selectTarget = () => selectRegion(region);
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
      // 0085-FEAT: the Entry panel holds exactly one historical day, so every
      // fragment in this DOM can be selected in place.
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
      if (preferredFit === 'selection' && data.hasMarquee) fitSelection(data);
      else if (!data.hasMarquee || pageChanged || leavingSelectedRegion || view.width === 1) fitPage();
      else keepMarqueeVisible(data);

      setNavigationLink(previousSlot, index - 1, '← Previous fragment', 'data-previous-fragment');
      setNavigationLink(nextSlot, index + 1, 'Next fragment →', 'data-next-fragment');
      if (addHistory) window.history.pushState({ fragmentId: data.id }, '', data.url);
    };

    fragments.forEach((fragment, index) => {
      const selector = fragment.querySelector('[data-fragment-selector]');
      selector.addEventListener('click', event => {
        if (event.target.closest('a')) return;
        if (index === selectedIndex && overlayQuery.matches) return; // that tap shows the bar
        selectFragment(index, true);
      });
      selector.addEventListener('keydown', event => {
        if (event.target !== selector || (event.key !== 'Enter' && event.key !== ' ')) return;
        event.preventDefault();
        selectFragment(index, true);
      });
    });

    reader.querySelectorAll('[data-viewer-action]').forEach(button => {
      button.addEventListener('click', () => {
        const bounds = surface.getBoundingClientRect();
        const centreX = bounds.left + bounds.width / 2;
        const centreY = bounds.top + bounds.height / 2;
        const action = button.dataset.viewerAction;
        if (action === 'zoom-in') zoomAt(centreX, centreY, 0.8);
        if (action === 'zoom-out') zoomAt(centreX, centreY, 1.25);
        if (action === 'fit-page') { setPreferredFit('page'); fitPage(); }
        if (action === 'fit-selection') { setPreferredFit('selection'); fitSelection(metadata(fragments[selectedIndex])); }
        if (action === 'toggle-display') {
          const data = metadata(fragments[selectedIndex]);
          if (button.disabled || !data.hasMarquee) return;
          preferredShowAllMarquees = !preferredShowAllMarquees;
          saveDisplayMode(preferredShowAllMarquees);
          renderDisplayMode(data);
          renderMarqueeTargets(data);
          // Every region on the physical page must be inside the viewport in
          // Show all mode; retain the selected focus outline in both modes.
          applyFit(data);
        }
        // 0085-FEAT: viewer actions live in the menu; show their effect.
        if (menu) menu.open = false;
        showPanel(panelIndex('source'), true);
        surface.focus({ preventScroll: true });
      });
    });

    surface.addEventListener('wheel', event => {
      if (document.activeElement !== surface) return;
      event.preventDefault();
      zoomAt(event.clientX, event.clientY, Math.exp(event.deltaY * 0.0015));
    }, { passive: false });

    surface.addEventListener('pointerdown', event => {
      surface.focus({ preventScroll: true });
      surface.setPointerCapture(event.pointerId);
      pointers.set(event.pointerId, { x: event.clientX, y: event.clientY });
      previousPointer = { x: event.clientX, y: event.clientY };
      previousPinch = null;
      // 0085-FEAT G1 (Photos-style): in the pager a horizontal swipe on the
      // image changes panel when the image is fitted, or when it is zoomed and
      // already at the edge the finger is moving away from; otherwise it pans.
      // A touch that hardly moves is a tap (see finishPointer), in every layout.
      if (pointers.size === 1) {
        const pager = isPager();
        gesture = { mode: 'undecided', startX: event.clientX, startY: event.clientY, startTime: event.timeStamp,
                    startScroll: panelsBox ? panelsBox.scrollLeft : 0, lastX: event.clientX, lastTime: event.timeStamp,
                    velocity: 0,
                    atLeft: pager && view.x <= page.width * 0.002,
                    atRight: pager && view.x + view.width >= page.width * 0.998 };
      } else {
        cancelSwipe();
      }
    });
    surface.addEventListener('pointermove', event => {
      if (!pointers.has(event.pointerId)) return;
      pointers.set(event.pointerId, { x: event.clientX, y: event.clientY });
      const values = Array.from(pointers.values());
      if (values.length === 1 && gesture) {
        const dx = event.clientX - gesture.startX;
        const dy = event.clientY - gesture.startY;
        if (gesture.mode === 'undecided' && Math.max(Math.abs(dx), Math.abs(dy)) > 8) {
          const horizontal = Math.abs(dx) > Math.abs(dy);
          gesture.mode = horizontal && ((dx > 0 && gesture.atLeft) || (dx < 0 && gesture.atRight)) ? 'swipe' : 'pan';
          if (gesture.mode === 'swipe') panelsBox.style.scrollSnapType = 'none';
        }
        if (gesture.mode === 'swipe') {
          const elapsed = Math.max(1, event.timeStamp - gesture.lastTime);
          gesture.velocity = (event.clientX - gesture.lastX) / elapsed;
          gesture.lastX = event.clientX;
          gesture.lastTime = event.timeStamp;
          panelsBox.scrollLeft = gesture.startScroll - dx;
          previousPointer = { x: event.clientX, y: event.clientY };
          return;
        }
        if (gesture.mode === 'undecided') return;
      }
      if (values.length === 1 && previousPointer) {
        const previousSourcePoint = sourcePoint(previousPointer.x, previousPointer.y);
        const currentSourcePoint = sourcePoint(event.clientX, event.clientY);
        view.x -= currentSourcePoint.x - previousSourcePoint.x;
        view.y -= currentSourcePoint.y - previousSourcePoint.y;
        previousPointer = { x: event.clientX, y: event.clientY };
        if (isPager()) keepViewOnPage();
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
      if (pointers.size === 0 && gesture) {
        const finished = gesture;
        gesture = null;
        if (finished.mode === 'swipe') {
          const dx = event.clientX - finished.startX;
          const width = panelsBox.clientWidth;
          let step = 0;
          if (dx < -width * 0.2 || finished.velocity < -0.5) step = 1;
          else if (dx > width * 0.2 || finished.velocity > 0.5) step = -1;
          showPanel(currentPanel + step, true);
          window.setTimeout(() => { panelsBox.style.scrollSnapType = ''; }, 400);
        } else if (finished.mode === 'undecided' && event.type === 'pointerup'
                   && event.timeStamp - finished.startTime < 500) {
          // 0085-FEAT: a tap inside another entry's region selects that entry
          // (shown or dimmed); a tap anywhere else is a bar / double-tap tap.
          const region = regionAt(event.clientX, event.clientY);
          if (region) {
            window.clearTimeout(pendingTap);
            lastTap = null;
            selectRegion(region);
          } else {
            handleSourceTap(event.clientX, event.clientY, event.timeStamp);
          }
        }
      }
    };
    surface.addEventListener('pointerup', finishPointer);
    surface.addEventListener('pointercancel', finishPointer);

    if (expandButton) expandButton.addEventListener('click', () => {
      const expanded = !viewer.classList.contains('is-expanded');
      viewer.classList.toggle('is-expanded', expanded);
      expandButton.setAttribute('aria-expanded', String(expanded));
      expandButton.textContent = expanded ? 'Close expanded image' : 'Expand image';
      document.body.classList.toggle('viewer-is-expanded', expanded);
      window.requestAnimationFrame(fitPage);
    });

    window.addEventListener('keydown', event => {
      if (event.key === 'Escape' && expandButton && viewer.classList.contains('is-expanded')) expandButton.click();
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
    renderFitButtons();
    applyFit(metadata(fragments[selectedIndex]));
    showPanel(currentPanel, false);
    chrome.showBriefly(); // so the bar is known to be there
    const monthPanel = panels[panelIndex('month')];
    const currentDay = monthPanel?.querySelector('.month-day.is-current');
    if (monthPanel && currentDay) {
      const offset = currentDay.getBoundingClientRect().top - monthPanel.getBoundingClientRect().top;
      monthPanel.scrollTop = Math.max(0, offset - monthPanel.clientHeight / 3);
    }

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

  // 0085-FEAT: an open menu closes when the user taps or clicks elsewhere.
  document.addEventListener('pointerdown', event => {
    document.querySelectorAll('details.menu[open]').forEach(menu => {
      if (!menu.contains(event.target)) menu.open = false;
    });
  });

  initialiseCatalogueMedia();
  // 0085-FEAT: in Safari on iPhone/iPad or Chrome on Android, suggest adding Diaries to
  // the Home Screen, where it opens full-screen. Not shown when already opened from the
  // Home Screen, in other browsers or on computers; a dismissal is remembered for 30 days.
  const initialiseInstallHint = () => {
    const hint = document.querySelector('[data-install-hint]');
    if (!hint) return;
    const agent = navigator.userAgent || '';
    const appleTouch = /iPhone|iPad|iPod/.test(agent)
      || (/Macintosh/.test(agent) && navigator.maxTouchPoints > 1);
    const safari = /Safari\//.test(agent) && !/CriOS|FxiOS|EdgiOS|OPiOS|GSA\//.test(agent);
    // Chrome itself, not Edge, Samsung Internet, Opera, Firefox or an in-app WebView.
    const androidChrome = /Android/.test(agent) && /Chrome\//.test(agent)
      && !/EdgA|SamsungBrowser|OPR|Firefox|YaBrowser|; wv\)/.test(agent);
    const platform = appleTouch && safari ? 'ios' : (androidChrome ? 'android' : null);
    const standalone = navigator.standalone === true
      || window.matchMedia('(display-mode: standalone)').matches
      || window.matchMedia('(display-mode: fullscreen)').matches;
    if (!platform || standalone) return;
    hint.querySelectorAll('[data-install-steps]').forEach(steps => {
      steps.hidden = steps.dataset.installSteps !== platform;
    });
    window.addEventListener('appinstalled', () => { hint.hidden = true; });
    const key = 'diaries-install-hint-dismissed';
    try {
      const dismissed = Number(window.localStorage.getItem(key) || 0);
      if (Date.now() - dismissed < 30 * 24 * 60 * 60 * 1000) return;
    } catch (_) { /* show it; a dismissal then lasts for this page only */ }
    window.setTimeout(() => { hint.hidden = false; }, 1500);
    hint.querySelector('[data-install-hint-close]')?.addEventListener('click', () => {
      hint.hidden = true;
      try { window.localStorage.setItem(key, String(Date.now())); } catch (_) { /* ignore */ }
    });
  };

  // 0085-FEAT: the other pages (calendar index, year, preamble/epilogue, about, errors)
  // use the same auto-hiding bar as the reader.
  const initialiseSiteBar = () => {
    if (document.querySelector('[data-month-reader]')) return;
    const bar = document.querySelector('.site-bar');
    const main = document.querySelector('main');
    if (!bar || !main) return;
    const body = document.body;
    // The bar stays in place when the page's content fits on the screen below it; it only
    // hides (bar-auto) when space is short, under the same conditions as the reader.
    const contentFits = () => {
      const wasAuto = body.classList.contains('bar-auto');
      body.classList.remove('bar-auto');
      const last = main.lastElementChild || main;
      const bottom = last.getBoundingClientRect().bottom + window.scrollY;
      if (wasAuto) body.classList.add('bar-auto');
      return bottom <= window.innerHeight;
    };
    const update = () => {
      const auto = overlayQuery.matches && !contentFits();
      body.classList.toggle('bar-auto', auto);
      return auto;
    };
    const chrome = createAutoHideBar({ root: body, bar, menu: bar.querySelector('details.menu'),
      active: () => body.classList.contains('bar-auto') });
    onPlainTap(document, target => bar.contains(target) || Boolean(target.closest('[data-install-hint]')),
      () => chrome.toggle());
    let pending = 0;
    const schedule = () => {
      window.cancelAnimationFrame(pending);
      pending = window.requestAnimationFrame(update);
    };
    window.addEventListener('resize', schedule);
    overlayQuery.addEventListener?.('change', schedule);
    if (update()) chrome.showBriefly();
  };

  initialiseMonthReader();
  initialiseSiteBar();
  initialiseLegacySourcePage();
  initialiseInstallHint();
})();
