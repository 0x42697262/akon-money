// Register the Chart.js pieces we use, once, app-wide. Everything is bundled
// (no CDN) so it works inside Tauri's webview.
import {
  Chart as ChartJS,
  Title,
  Tooltip,
  Legend,
  LineController,
  BarController,
  DoughnutController,
  ArcElement,
  LineElement,
  PointElement,
  BarElement,
  CategoryScale,
  LinearScale,
  Filler,
} from "chart.js";
// Pinch (touch) / wheel zoom + drag-pan for the dense daily-trend chart.
import zoomPlugin from "chartjs-plugin-zoom";

ChartJS.register(
  Title,
  Tooltip,
  Legend,
  LineController,
  BarController,
  DoughnutController,
  ArcElement,
  LineElement,
  PointElement,
  BarElement,
  CategoryScale,
  LinearScale,
  Filler,
  zoomPlugin
);
